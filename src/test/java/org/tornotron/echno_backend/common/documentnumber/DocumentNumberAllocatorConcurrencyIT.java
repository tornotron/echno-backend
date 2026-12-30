package org.tornotron.echno_backend.common.documentnumber;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.organization.DocumentNumberPrefixBackfill;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves the allocation against a real CockroachDB, which is the only place the claim can be
 * tested: what stops two callers taking the same number is the engine's own conflict handling
 * on the counter row, and no in-memory stand-in reproduces that.
 *
 * <p>Eight threads allocate at once for one organization and one document type. The assertion
 * is not merely that the numbers differ but that they are exactly the first eight, so a run
 * that quietly skipped or repeated one fails. Replace the single upsert with a read followed
 * by a write and this test reports duplicates.
 *
 * <p>Each caller goes through {@link TransactionRetryTemplate} the way the services do, since
 * restarting an aborted transaction is half of what makes the allocation correct: under
 * SERIALIZABLE the loser of a conflict is told to run again rather than made to wait forever.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({DocumentNumberAllocator.class, TransactionRetryTemplate.class,
        TransactionalWorkRunner.class, SimpleMeterRegistry.class})
@TestPropertySource(properties = {
        "echno.transaction.retry.initial-backoff-millis=0",
        "echno.transaction.retry.max-backoff-millis=5",
        "echno.transaction.retry.max-attempts=20"
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DocumentNumberAllocatorConcurrencyIT extends AbstractIntegrationTest {

    private static final int CALLERS = 8;

    private static final LocalDate DATE = LocalDate.of(2027, 2, 1);

    @Autowired
    private DocumentNumberAllocator allocator;

    @Autowired
    private TransactionRetryTemplate retryTemplate;

    @Autowired
    private PlatformTransactionManager txManager;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentAllocations_eachGetTheirOwnNumber() throws Exception {
        Long orgId = new TransactionTemplate(txManager).execute(status -> {
            Organization org = new Organization();
            org.setOrganizationName("Allocator Org");
            org.setOrganizationAddress("addr");
            org.setOrganizationEmail("allocator@example.test");
            org.setOrganizationPhone("0000000000");
            entityManager.persist(org);
            entityManager.flush();
            return org.getId();
        });

        CountDownLatch startLine = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(CALLERS);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int caller = 0; caller < CALLERS; caller++) {
                Callable<String> allocateOnce = () -> {
                    startLine.await();
                    return retryTemplate.execute("test.allocate",
                            () -> allocator.allocate(DocumentNumberType.PURCHASE_ORDER, orgId, null));
                };
                results.add(pool.submit(allocateOnce));
            }
            startLine.countDown();

            List<String> numbers = new ArrayList<>();
            for (Future<String> result : results) {
                numbers.add(result.get(60, TimeUnit.SECONDS));
            }

            assertThat(numbers).doesNotHaveDuplicates();
            // Eight first allocations race to store the organization's default prefix; one stores it
            // and every number is printed under it.
            String prefix = prefixOf(orgId);
            assertThat(prefix).isNotNull();
            assertThat(numbers).allSatisfy(number -> assertThat(number).matches(prefix + "-PO-\\d{4}/\\d{4}"));
            assertThat(numbers.stream().map(DocumentNumberAllocatorConcurrencyIT::sequenceOf).sorted().toList())
                    .containsExactlyElementsOf(IntStream.rangeClosed(1, CALLERS).boxed().toList());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void countersAreSeparatePerOrganizationAndPerType() {
        Long first = newOrganization("counter-a@example.test");
        Long second = newOrganization("counter-b@example.test");

        LocalDate date = LocalDate.of(2027, 2, 1);
        String firstPo = retryTemplate.execute("test.allocate",
                () -> allocator.allocate(DocumentNumberType.PURCHASE_ORDER, first, date));
        String firstPoAgain = retryTemplate.execute("test.allocate",
                () -> allocator.allocate(DocumentNumberType.PURCHASE_ORDER, first, date));
        String secondPo = retryTemplate.execute("test.allocate",
                () -> allocator.allocate(DocumentNumberType.PURCHASE_ORDER, second, date));
        String firstIndent = retryTemplate.execute("test.allocate",
                () -> allocator.allocate(DocumentNumberType.INDENT, first, date));

        // A second tenant starts at one of its own, and draws nothing from the first tenant's
        // counter, which is the whole point of scoping the counter and the unique index to the
        // organization.
        String p1 = prefixOf(first);
        String p2 = prefixOf(second);
        assertThat(firstPo).isEqualTo(p1 + "-PO-0001/2027");
        assertThat(firstPoAgain).isEqualTo(p1 + "-PO-0002/2027");
        assertThat(secondPo).isEqualTo(p2 + "-PO-0001/2027");
        assertThat(firstIndent).isEqualTo(p1 + "-IND-0001/2027");
    }

    /**
     * The finance and inspection families draw their number in a transaction of their own while
     * the caller's create is still open, and none of those callers restart on 40001. Twelve
     * callers, each holding its own outer transaction the way a service method does, must still
     * come away with exactly the first twelve numbers: the short transaction restarts itself on
     * a serialization abort and never hands one to the caller.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentOwnTransactionAllocations_insideCallerTransactions_eachGetTheirOwnNumber() throws Exception {
        // Below the pool size: each caller holds one connection for its own transaction and
        // borrows a second for the allocation.
        int callers = 12;
        Long orgId = newOrganization("own-tx@example.test");
        TransactionTemplate callerTransaction = new TransactionTemplate(txManager);

        CountDownLatch startLine = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        List<Future<String>> results = new ArrayList<>();
        try {
            for (int caller = 0; caller < callers; caller++) {
                results.add(pool.submit(() -> {
                    startLine.await();
                    return callerTransaction.execute(status ->
                            allocator.allocateInOwnTransaction(DocumentNumberType.INSPECTION, orgId, null));
                }));
            }
            startLine.countDown();

            List<String> numbers = new ArrayList<>();
            for (Future<String> result : results) {
                numbers.add(result.get(60, TimeUnit.SECONDS));
            }

            assertThat(numbers).doesNotHaveDuplicates();
            String prefix = prefixOf(orgId);
            assertThat(numbers).allSatisfy(number -> assertThat(number).matches(prefix + "-INSP-\\d{4}/\\d{4}"));
            List<Integer> sequences = numbers.stream()
                    .map(DocumentNumberAllocatorConcurrencyIT::sequenceOf)
                    .sorted()
                    .toList();
            assertThat(sequences).containsExactlyElementsOf(
                    IntStream.rangeClosed(1, callers).boxed().toList());
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * A number drawn in its own transaction is spent even when the caller's create then rolls
     * back, which is how the old counter behaved and what the finance and inspection flows were
     * written against. The next caller gets the number after it, never the same one.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void ownTransactionAllocation_survivesTheCallersRollback() {
        Long orgId = newOrganization("own-tx-rollback@example.test");
        TransactionTemplate callerTransaction = new TransactionTemplate(txManager);

        String rolledBack = callerTransaction.execute(status -> {
            String number = allocator.allocateInOwnTransaction(DocumentNumberType.RECEIPT, orgId, DATE);
            status.setRollbackOnly();
            return number;
        });
        String next = callerTransaction.execute(status ->
                allocator.allocateInOwnTransaction(DocumentNumberType.RECEIPT, orgId, DATE));

        // The prefix stored with the first number is not rolled back with the caller either.
        String prefix = prefixOf(orgId);
        assertThat(rolledBack).isEqualTo(prefix + "-RCP-0001/2027");
        assertThat(next).isEqualTo(prefix + "-RCP-0002/2027");
    }

    /**
     * The year in a number is the document date's label, and the counter behind it runs on: the
     * last order of 2026 and the first of 2027 are consecutive, and nothing restarts on 1 January
     * or on 1 April.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void theCounterDoesNotRestartAcrossAYearBoundary() {
        Long orgId = newOrganization("year-boundary@example.test");

        String december = drawPurchaseOrder(orgId, LocalDate.of(2026, 12, 31));
        String january = drawPurchaseOrder(orgId, LocalDate.of(2027, 1, 1));
        String march = drawPurchaseOrder(orgId, LocalDate.of(2027, 3, 31));
        String april = drawPurchaseOrder(orgId, LocalDate.of(2027, 4, 1));

        String p = prefixOf(orgId);
        assertThat(List.of(december, january, march, april)).containsExactly(
                p + "-PO-0001/2026", p + "-PO-0002/2027", p + "-PO-0003/2027", p + "-PO-0004/2027");
        Long counterRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM document_counter WHERE organization_id = ?", Long.class, orgId);
        assertThat(counterRows).isEqualTo(1L);
    }

    /**
     * The organization's settings are read at each allocation: a new prefix or the month applies
     * to the next number, the sequence runs on, and numbers already issued are not touched.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void aSettingsChangeAppliesToTheNextNumberAndTheSequenceRunsOn() {
        Long orgId = newOrganization("settings-change@example.test");

        String before = drawPurchaseOrder(orgId, LocalDate.of(2027, 3, 9));
        String defaultPrefix = prefixOf(orgId);
        jdbcTemplate.update("UPDATE organization SET document_number_prefix = 'SCH', "
                + "document_number_include_month = true WHERE id = ?", orgId);
        String after = drawPurchaseOrder(orgId, LocalDate.of(2027, 3, 9));
        String invoice = new TransactionTemplate(txManager).execute(status ->
                allocator.issue(DocumentNumberType.INVOICE, orgId, LocalDate.of(2027, 3, 9)));

        assertThat(before).isEqualTo(defaultPrefix + "-PO-0001/2027");
        assertThat(after).isEqualTo("SCH-PO-0002/03/2027");
        assertThat(invoice).isEqualTo("SCH/0001/2027");
    }

    /**
     * An organization with no prefix gets its default stored by whichever comes first, its first
     * document number or the startup backfill, and both pick the same one: the derivation from the
     * name that skips prefixes already in use. Two organizations with one name, and a third already
     * holding the first candidate, show the collision handling is shared.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void theFirstNumberAndTheBackfillStoreTheSameDefaultPrefix() {
        Long holder = newOrganization("twin-holder@example.test", "Twin Builders");
        jdbcTemplate.update("UPDATE organization SET document_number_prefix = 'TWI' WHERE id = ?", holder);
        Long viaNumber = newOrganization("twin-number@example.test", "Twin Builders");
        Long viaBackfill = newOrganization("twin-backfill@example.test", "Twin Builders");
        assertThat(prefixOf(viaNumber)).isNull();
        assertThat(prefixOf(viaBackfill)).isNull();

        String expectedFirst = allocator.defaultPrefixFor("Twin Builders");
        String number = drawPurchaseOrder(viaNumber, LocalDate.of(2027, 3, 9));

        assertThat(expectedFirst).isNotEqualTo("TWI");
        assertThat(prefixOf(viaNumber)).isEqualTo(expectedFirst);
        assertThat(number).startsWith(expectedFirst + "-PO-");

        String expectedSecond = allocator.defaultPrefixFor("Twin Builders");
        new DocumentNumberPrefixBackfill(jdbcTemplate, retryTemplate, allocator).run();

        assertThat(prefixOf(viaBackfill)).isEqualTo(expectedSecond).isNotIn("TWI", expectedFirst);
        assertThat(prefixOf(viaNumber)).isEqualTo(expectedFirst);
        assertThat(drawPurchaseOrder(viaBackfill, LocalDate.of(2027, 3, 9)))
                .isEqualTo(expectedSecond + "-PO-0001/2027");
        // A prefix already stored is never replaced by either path.
        assertThat(allocator.storeDefaultPrefix(holder, "Twin Builders")).isEqualTo("TWI");
    }

    private String prefixOf(Long orgId) {
        return jdbcTemplate.queryForObject(
                "SELECT document_number_prefix FROM organization WHERE id = ?", String.class, orgId);
    }

    private String drawPurchaseOrder(Long orgId, LocalDate date) {
        return retryTemplate.execute("test.allocate",
                () -> allocator.allocate(DocumentNumberType.PURCHASE_ORDER, orgId, date));
    }

    /** The sequence part of a standard number, {@code 42} in {@code SCH-PO-0042/2027}. */
    private static int sequenceOf(String number) {
        String beforeYear = number.substring(0, number.indexOf('/'));
        return Integer.parseInt(beforeYear.substring(beforeYear.lastIndexOf('-') + 1));
    }

    private Long newOrganization(String email) {
        return newOrganization(email, "Org " + email);
    }

    private Long newOrganization(String email, String name) {
        return new TransactionTemplate(txManager).execute(status -> {
            Organization org = new Organization();
            org.setOrganizationName(name);
            org.setOrganizationAddress("addr");
            org.setOrganizationEmail(email);
            org.setOrganizationPhone("0000000000");
            entityManager.persist(org);
            entityManager.flush();
            return org.getId();
        });
    }
}
