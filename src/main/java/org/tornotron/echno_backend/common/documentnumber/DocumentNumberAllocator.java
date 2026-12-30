package org.tornotron.echno_backend.common.documentnumber;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.retry.SerializationFailureDetector;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.LongSupplier;

/**
 * Hands out the next document number for a tenant and a document family. It is the only place a
 * document number is issued.
 *
 * <p>The counter is one row per {@code (organization, document type)} in {@code document_counter},
 * and it never restarts: the year (and, if the organization asks for it, the month) in the number
 * is the document date's, printed as a label, so the January and April resets of the old per-year
 * counters are gone. The organization's prefix and month setting are read from the organization
 * row on every allocation, so a change applies to the next number and to nothing already issued.
 * How the parts are written is {@link DocumentNumberFormat}'s business.
 *
 * <h2>Why one statement</h2>
 *
 * <p>The allocation is a single {@code INSERT ... ON CONFLICT ... DO UPDATE ... RETURNING}.
 * Read-then-write would be wrong here whatever isolation the database ran at, because two
 * transactions can read the same counter before either writes. As one statement, the row is the
 * point of conflict: the second writer blocks on the first one's write intent and increments what
 * the first committed, and if waiting pushes its timestamp past something it already read,
 * CockroachDB aborts it with SQLSTATE 40001 rather than let it commit on a stale value. Two
 * committed transactions cannot hold the same number. The per-organization unique index on each
 * number column is the backstop, not the mechanism.
 *
 * <h2>Which transaction the number is drawn in</h2>
 *
 * <p>{@link #issue} draws it as the family's {@link DocumentNumberType.Drawing} says, so callers
 * do not choose and a family can change mode in one place:
 * <ul>
 *   <li>{@link #allocate} and {@link #allocateAbove} run in the caller's transaction: no gap on
 *       rollback, the counter locked until the caller commits, and the caller restarts on 40001
 *       through {@link org.tornotron.echno_backend.common.retry.TransactionRetryTemplate}.</li>
 *   <li>{@link #allocateInOwnTransaction} runs the same upsert in a short transaction of its own,
 *       commits it before returning and restarts it itself on 40001. The price is a gap when the
 *       caller then rolls back. Bills, payments, journal entries and inspections draw this way
 *       because their create flows are not wrapped in a retry and some hold their transaction a
 *       long time.</li>
 * </ul>
 *
 * <p>The two GST invoice series draw in the caller's transaction, so they are gap-free; their
 * create and approval flows run whole under {@code TransactionRetryTemplate}.
 */
@Component
public class DocumentNumberAllocator {

    /**
     * Allocates in one round trip. {@code last_allocated} holds the highest number issued so far,
     * so a first allocation inserts 1 and every later one returns the value it has just written.
     */
    private static final String ALLOCATE_SQL = """
            INSERT INTO document_counter
                (organization_id, document_type, last_allocated, created_at, updated_at)
            VALUES (?, ?, 1, current_timestamp, current_timestamp)
            ON CONFLICT (organization_id, document_type)
            DO UPDATE SET last_allocated = document_counter.last_allocated + 1,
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
            INSERT INTO document_counter
                (organization_id, document_type, last_allocated, created_at, updated_at)
            VALUES (?, ?, ?, current_timestamp, current_timestamp)
            ON CONFLICT (organization_id, document_type)
            DO UPDATE SET last_allocated = greatest(document_counter.last_allocated + 1,
                                                    excluded.last_allocated),
                          updated_at = current_timestamp
            RETURNING last_allocated
            """;

    /** The organization's numbering settings, and its name for a prefix it has not been given yet. */
    private static final String SCHEME_SQL = """
            SELECT organization_name, document_number_prefix, document_number_include_month
            FROM organization
            WHERE id = ?
            """;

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

    /** "Today" is a site date, so a document with no date of its own is dated in the sites' zone. */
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

    /** {@link #issue(DocumentNumberType, Long, LocalDate)} for a document dated today. */
    public String issue(DocumentNumberType type, Long organizationId) {
        return issue(type, organizationId, null);
    }

    /**
     * Issues the next number of {@code type} for {@code organizationId}, in the transaction the
     * family's {@link DocumentNumberType#getDrawing()} names. This is what create flows call.
     *
     * @param documentDate the document's own date, whose year (and month) the number carries, or
     *                     null for today's site date
     * @return the formatted number, for example {@code SCH-PO-0042/2027} or {@code SCH/0123/2027}
     */
    public String issue(DocumentNumberType type, Long organizationId, @Nullable LocalDate documentDate) {
        return switch (type.getDrawing()) {
            case CALLERS_TRANSACTION -> allocate(type, organizationId, documentDate);
            case OWN_TRANSACTION -> allocateInOwnTransaction(type, organizationId, documentDate);
        };
    }

    /**
     * Issues the next number of {@code type} in the caller's transaction, which must be the one
     * that saves the document: the number is only spent if that transaction commits.
     *
     * @param documentDate the document's own date, or null for today's site date
     */
    public String allocate(DocumentNumberType type, Long organizationId, @Nullable LocalDate documentDate) {
        NumberingScheme scheme = schemeOf(organizationId);
        Long sequence = jdbcTemplate.queryForObject(
                ALLOCATE_SQL, Long.class, organizationId, type.name());
        return DocumentNumberFormat.format(type, scheme, sequence, dateOrToday(documentDate));
    }

    /**
     * Issues the next number like {@link #allocate}, but never one at or below the highest
     * sequence the document table already holds for this tenant.
     *
     * <p>Use it for a document family whose rows can arrive without passing through the allocator,
     * such as restored or seeded data. The floor is read in the caller's transaction, so under
     * SERIALIZABLE a concurrent insert into the same range aborts one of the two with SQLSTATE
     * 40001 and the retry reads the new highest number.
     *
     * @param highestInUse the highest sequence already present in the document table for this
     *                     tenant, whatever the year or prefix of the number it came from, or 0
     * @param documentDate the document's own date, or null for today's site date
     */
    public String allocateAbove(DocumentNumberType type, Long organizationId, LongSupplier highestInUse,
                                @Nullable LocalDate documentDate) {
        NumberingScheme scheme = schemeOf(organizationId);
        long floor = highestInUse.getAsLong() + 1;
        Long sequence = jdbcTemplate.queryForObject(
                ALLOCATE_ABOVE_SQL, Long.class, organizationId, type.name(), floor);
        return DocumentNumberFormat.format(type, scheme, sequence, dateOrToday(documentDate));
    }

    /**
     * Issues the next number of {@code type} in a transaction of its own, committed before this
     * returns, so the number is spent whether or not the caller's transaction later commits.
     *
     * <p>Safe to call inside or outside a caller's transaction: the caller's is suspended for the
     * length of the one statement. A serialization abort restarts the short transaction here, up
     * to {@value #OWN_TRANSACTION_ATTEMPTS} times, and never reaches the caller's.
     *
     * @param organizationId the tenant the counter belongs to, which must already be committed
     * @param documentDate   the document's own date, or null for today's site date
     */
    public String allocateInOwnTransaction(DocumentNumberType type, Long organizationId,
                                           @Nullable LocalDate documentDate) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= OWN_TRANSACTION_ATTEMPTS; attempt++) {
            try {
                return ownTransaction.execute(status -> allocate(type, organizationId, documentDate));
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
     * The organization's numbering scheme. An organization with no prefix yet (one created before
     * prefixes existed, not yet reached by the startup backfill) is given its default here, in the
     * transaction that draws the number, so it never issues a number under one prefix and its next
     * under another.
     */
    NumberingScheme schemeOf(Long organizationId) {
        OrganizationNumbering row = jdbcTemplate.queryForObject(SCHEME_SQL, (rs, rowNum) -> new OrganizationNumbering(
                rs.getString("organization_name"),
                rs.getString("document_number_prefix"),
                rs.getBoolean("document_number_include_month")), organizationId);
        String prefix = row.prefix() != null ? row.prefix() : storeDefaultPrefix(organizationId, row.name());
        return new NumberingScheme(prefix, row.includeMonth());
    }

    /**
     * Gives an organization that has no prefix the default {@link #defaultPrefixFor} picks, and
     * returns the prefix it then has. Only a null is filled, so a prefix set meanwhile, by its admin
     * or by another allocation, is kept and returned. The startup backfill fills prefixes through
     * this same method, so both paths pick the same default.
     */
    public String storeDefaultPrefix(Long organizationId, String organizationName) {
        String derived = defaultPrefixFor(organizationName);
        int updated = jdbcTemplate.update(
                "UPDATE organization SET document_number_prefix = ? WHERE id = ? AND document_number_prefix IS NULL",
                derived, organizationId);
        if (updated == 1) {
            return derived;
        }
        return jdbcTemplate.queryForObject(
                "SELECT document_number_prefix FROM organization WHERE id = ?", String.class, organizationId);
    }

    /**
     * The default prefix for an organization of this name: the first candidate no other organization
     * already uses, or the first candidate when all are in use. See {@link DocumentNumberPrefix}.
     */
    public String defaultPrefixFor(String organizationName) {
        Set<String> taken = new HashSet<>(jdbcTemplate.queryForList(
                "SELECT DISTINCT document_number_prefix FROM organization WHERE document_number_prefix IS NOT NULL",
                String.class));
        return DocumentNumberPrefix.deriveFrom(organizationName, taken::contains);
    }

    /**
     * The site date of a timestamp stored in UTC, the way the application stores every
     * {@code LocalDateTime}; null stays null, so the number falls back to today.
     */
    @Nullable
    public LocalDate siteDateOf(@Nullable LocalDateTime utc) {
        return utc == null ? null : utc.atZone(ZoneOffset.UTC).withZoneSameInstant(siteClock.getZone()).toLocalDate();
    }

    /** The organization row as numbering reads it. */
    record OrganizationNumbering(String name, @Nullable String prefix, boolean includeMonth) {
    }

    private LocalDate dateOrToday(@Nullable LocalDate documentDate) {
        return documentDate != null ? documentDate : LocalDate.now(siteClock);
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
}
