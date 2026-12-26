package org.tornotron.echno_backend.common.documentnumber;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.retry.SerializationFailureDetector;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;

import java.time.Clock;
import java.time.LocalDate;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntToLongFunction;

/**
 * Hands out the next document number for a tenant, a document family and a year. It is the
 * only place a document number is issued: the finance and inspection families that used to
 * draw from the separate {@code document_sequence} counter were moved here, and that counter is
 * no longer written (see {@code docs/specs/2026-12-26-single-document-numbering.md}).
 *
 * <p>Numbers used to be invented by the browser from the list it happened to have loaded, so
 * two people on the New Purchase Order screen at the same moment proposed the same number and
 * the second save was rejected. The number is issued here instead, from a counter row per
 * {@code (organization, document type, year)} in {@code document_number_sequence}. The year is
 * the calendar or the fiscal year as {@link DocumentNumberType#getNumberingYear()} says, read on
 * the {@link SiteClock} so it turns over at midnight at the sites.
 *
 * <h2>Why one statement</h2>
 *
 * <p>The allocation is a single {@code INSERT ... ON CONFLICT ... DO UPDATE ... RETURNING}.
 * Read-then-write would be wrong here whatever isolation the database ran at, because two
 * transactions can read the same counter before either writes. As one statement, the row is
 * the point of conflict:
 *
 * <ul>
 *   <li>The first transaction to touch the counter row leaves a write intent on it. The second
 *       blocks on that intent rather than reading around it, and only proceeds once the first
 *       has committed or aborted, at which point it increments the value the first left.</li>
 *   <li>If waiting pushes the second transaction's timestamp past something it has already
 *       read, CockroachDB aborts it with SQLSTATE 40001 rather than let it commit on a stale
 *       snapshot. The whole unit of work then runs again through
 *       {@link org.tornotron.echno_backend.common.retry.TransactionRetryTemplate}, which
 *       re-reads the counter and allocates the next number after the winner's.</li>
 * </ul>
 *
 * <p>Either way, two committed transactions cannot come away with the same number: that would
 * require both to have read the same counter value and both to have committed, which is exactly
 * what SERIALIZABLE forbids.
 *
 * <h2>Which transaction the number is drawn in</h2>
 *
 * <p>{@link #allocate} and {@link #allocateAbove} run in the caller's transaction, so the counter advances only if the create commits;
 * a rolled back create returns its number to the pool rather than leaving a gap. The cost is
 * that the counter row stays locked until the caller commits, which serialises concurrent
 * creates of the same document type within one tenant. That is the intended trade at the volume
 * these documents are raised, and it is why the lock is taken as late as the create flow allows.
 * The caller must restart its whole transaction on 40001, through
 * {@link org.tornotron.echno_backend.common.retry.TransactionRetryTemplate}.
 *
 * <p>{@link #allocateInOwnTransaction} draws the number in a short transaction of its own and
 * commits it before returning, so the counter row is locked for one statement whatever the
 * caller goes on to do. It restarts that short transaction itself on 40001, which is safe
 * because it holds nothing but the counter. The price is a gap when the caller then rolls back.
 * The finance and inspection families use it because their create flows were written against
 * the old counter, which behaved this way: they are not wrapped in a retry, and some (journal
 * posting inside an invoice approval, a compliance batch) hold their transaction for longer
 * than a single create.
 *
 * <p>The per-organization unique index on the number column is the backstop, not the mechanism.
 * If a number ever were issued twice (a counter seeded behind the rows already in the table, say)
 * the insert is rejected with SQLSTATE 23505, and the callers nominate that as a retryable
 * conflict so the next attempt allocates a fresh number instead of answering the user with a 500.
 */
@Component
public class DocumentNumberAllocator {

    /**
     * Allocates and formats in one round trip. {@code last_allocated} holds the highest number
     * issued so far, so a first allocation inserts 1 and every later one returns the value it
     * has just written.
     */
    private static final String ALLOCATE_SQL = """
            INSERT INTO document_number_sequence
                (organization_id, document_type, sequence_year, last_allocated, created_at, updated_at)
            VALUES (?, ?, ?, 1, current_timestamp, current_timestamp)
            ON CONFLICT (organization_id, document_type, sequence_year)
            DO UPDATE SET last_allocated = document_number_sequence.last_allocated + 1,
                          updated_at = current_timestamp
            RETURNING last_allocated
            """;

    /**
     * The same upsert, with a floor: the counter moves to whichever is higher, one past its own
     * value or one past the highest number already used in the document table. A counter that
     * fell behind the rows (rows restored or inserted without going through the allocator)
     * therefore jumps past them instead of issuing a number that is already taken.
     */
    private static final String ALLOCATE_ABOVE_SQL = """
            INSERT INTO document_number_sequence
                (organization_id, document_type, sequence_year, last_allocated, created_at, updated_at)
            VALUES (?, ?, ?, ?, current_timestamp, current_timestamp)
            ON CONFLICT (organization_id, document_type, sequence_year)
            DO UPDATE SET last_allocated = greatest(document_number_sequence.last_allocated + 1,
                                                    excluded.last_allocated),
                          updated_at = current_timestamp
            RETURNING last_allocated
            """;

    /** Matches the six-digit padding the browser used, so old and new numbers sort together. */
    private static final String NUMBER_FORMAT = "%s-%d-%06d";

    /**
     * How many times {@link #allocateInOwnTransaction} starts its short transaction again after a
     * serialization abort. The transaction is one statement on one row, so an abort means another
     * allocation for the same counter committed in between, and the next attempt simply follows it.
     */
    static final int OWN_TRANSACTION_ATTEMPTS = 8;

    /** Upper bound of the jittered pause between two attempts, per attempt so far. */
    private static final long BACKOFF_STEP_MILLIS = 10L;

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate ownTransaction;

    /** "Today" is a site date, so the year in the number is read in the sites' zone (#1109). */
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    public DocumentNumberAllocator(JdbcTemplate jdbcTemplate, PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.ownTransaction.setName("DocumentNumberAllocator.allocateInOwnTransaction");
    }

    // Optional so a test context that imports this class alone keeps the default site zone.
    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    /**
     * Issues the next number of {@code type} for {@code organizationId} in the current year.
     *
     * <p>Must be called inside a transaction, and inside the same one that saves the document:
     * the number is only spent if that transaction commits.
     *
     * @param type           the document family, which decides the prefix and the counter row
     * @param organizationId the tenant the counter belongs to
     * @return the formatted number, for example {@code PO-2026-000007}
     */
    public String allocate(DocumentNumberType type, Long organizationId) {
        int year = currentYear(type);
        Long sequence = jdbcTemplate.queryForObject(
                ALLOCATE_SQL, Long.class, organizationId, type.name(), year);
        return NUMBER_FORMAT.formatted(type.getPrefix(), year, sequence);
    }

    /**
     * Issues the next number like {@link #allocate}, but never one at or below the highest
     * number the document table already holds for this tenant and year.
     *
     * <p>Use it for a document family whose rows can arrive without passing through the
     * allocator, such as restored or seeded data. The floor is read in the caller's transaction,
     * so under SERIALIZABLE a concurrent insert into the same range aborts one of the two with
     * SQLSTATE 40001 and the retry reads the new highest number.
     *
     * @param type           the document family, which decides the prefix and the counter row
     * @param organizationId the tenant the counter belongs to
     * @param highestInUse   given the year, the highest sequence number already present in the
     *                       document table for this tenant, or 0 when there is none
     * @return the formatted number, for example {@code LR-2026-000007}
     */
    public String allocateAbove(DocumentNumberType type, Long organizationId, IntToLongFunction highestInUse) {
        int year = currentYear(type);
        long floor = highestInUse.applyAsLong(year) + 1;
        Long sequence = jdbcTemplate.queryForObject(
                ALLOCATE_ABOVE_SQL, Long.class, organizationId, type.name(), year, floor);
        return NUMBER_FORMAT.formatted(type.getPrefix(), year, sequence);
    }

    /**
     * Issues the next number of {@code type} in a transaction of its own, committed before this
     * returns, so the number is spent whether or not the caller's transaction later commits.
     *
     * <p>Safe to call inside or outside a caller's transaction: the caller's is suspended for the
     * length of the one statement. A serialization abort restarts the short transaction here, up
     * to {@value #OWN_TRANSACTION_ATTEMPTS} times, and never reaches the caller's.
     *
     * @param type           the document family, which decides the prefix, the year and the counter row
     * @param organizationId the tenant the counter belongs to, which must already be committed
     * @return the formatted number, for example {@code INV-2027-000007}
     */
    public String allocateInOwnTransaction(DocumentNumberType type, Long organizationId) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= OWN_TRANSACTION_ATTEMPTS; attempt++) {
            try {
                return ownTransaction.execute(status -> allocate(type, organizationId));
            } catch (RuntimeException failure) {
                if (!SerializationFailureDetector.isSerializationFailure(failure)) {
                    throw failure;
                }
                lastFailure = failure;
                if (attempt < OWN_TRANSACTION_ATTEMPTS) {
                    pauseBefore(attempt + 1);
                }
            }
        }
        throw lastFailure;
    }

    /**
     * The year label a number of {@code type} issued on {@code siteDate} carries: the calendar
     * year, or for a fiscal-year family the year its fiscal year ends in.
     */
    public static int sequenceYear(DocumentNumberType type, LocalDate siteDate) {
        return type.getNumberingYear().labelFor(siteDate);
    }

    private int currentYear(DocumentNumberType type) {
        return sequenceYear(type, LocalDate.now(siteClock));
    }

    /**
     * Full jitter, growing with the attempt, so two allocations that aborted against each other
     * do not retry in step. Bounded at a few tens of milliseconds: the conflict is on one row and
     * clears as soon as the other statement commits.
     */
    private static void pauseBefore(int nextAttempt) {
        long ceiling = BACKOFF_STEP_MILLIS * nextAttempt;
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(ceiling + 1));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to allocate a document number", interrupted);
        }
    }

    /**
     * The prefix every number of {@code type} issued in {@code year} starts with, for example
     * {@code LR-2026-}, so a caller can look up the highest one already in use.
     */
    public static String yearPrefix(DocumentNumberType type, int year) {
        return type.getPrefix() + "-" + year + "-";
    }
}
