package org.tornotron.echno_backend.common.documentnumber;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the shape of the allocation: the number the caller gets back, the one statement
 * it takes to get there, and the transaction it is taken in. The concurrency behaviour that
 * statement buys is proven against a real database in {@link DocumentNumberAllocatorConcurrencyIT}.
 */
@ExtendWith(MockitoExtension.class)
class DocumentNumberAllocatorTest {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private PlatformTransactionManager transactionManager;

    private NumberingScheme scheme = new NumberingScheme("SCH", false);
    private String storedPrefix = "SCH";

    @BeforeEach
    void organizationScheme() {
        lenient().when(jdbcTemplate.queryForObject(anyString(),
                        ArgumentMatchers.<RowMapper<DocumentNumberAllocator.OrganizationNumbering>>any(),
                        any(Object[].class)))
                .thenAnswer(invocation -> new DocumentNumberAllocator.OrganizationNumbering(
                        "Schreiner Interiors", storedPrefix == null ? null : scheme.prefix(), scheme.includeMonth()));
    }

    private DocumentNumberAllocator allocatorAt(Clock clock) {
        DocumentNumberAllocator allocator = new DocumentNumberAllocator(jdbcTemplate, transactionManager);
        allocator.setSiteClock(clock);
        return allocator;
    }

    private DocumentNumberAllocator allocator() {
        return allocatorAt(at("2026-12-26T06:00:00Z"));
    }

    private static Clock at(String instant) {
        return Clock.fixed(Instant.parse(instant), IST);
    }

    private void counterReturns(long value) {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(value);
    }

    /** A serialization abort as the driver reports it, wrapped the way Spring translates it. */
    private static RuntimeException serializationFailure() {
        return new CannotAcquireLockException("restart transaction",
                new SQLException("restart transaction: TransactionRetryWithProtoRefreshError", "40001"));
    }

    @Test
    void allocate_writesThePrefixCodeSequenceAndTheDocumentDatesYear() {
        counterReturns(42L);

        assertThat(allocator().allocate(DocumentNumberType.PURCHASE_ORDER, 7L, LocalDate.of(2027, 3, 9)))
                .isEqualTo("SCH-PO-0042/2027");
    }

    @Test
    void allocate_carriesTheMonthWhenTheOrganizationAsksForIt() {
        scheme = new NumberingScheme("SCH", true);
        counterReturns(42L);

        assertThat(allocator().allocate(DocumentNumberType.PURCHASE_ORDER, 7L, LocalDate.of(2027, 3, 9)))
                .isEqualTo("SCH-PO-0042/03/2027");
    }

    @Test
    void allocate_givesAGstInvoiceTheCompactForm() {
        counterReturns(123L);

        assertThat(allocator().allocate(DocumentNumberType.INVOICE, 7L, LocalDate.of(2027, 3, 9)))
                .isEqualTo("SCH/0123/2027");
    }

    /** With no document date of its own, a document is dated today at the sites, not in UTC. */
    @Test
    void allocate_withNoDocumentDate_datesTheNumberOnTheSiteClock() {
        counterReturns(1L);

        // 00:15 on 1 January 2027 in India, still 31 December in UTC.
        String number = allocatorAt(at("2026-12-31T18:45:00Z"))
                .allocate(DocumentNumberType.PURCHASE_ORDER, 7L, null);

        assertThat(number).isEqualTo("SCH-PO-0001/2027");
    }

    /**
     * The counter has to be read and written by one statement, and its key carries no year: the
     * same row serves a document dated 31 December and one dated 1 January, so the sequence runs
     * on across the year and never restarts.
     */
    @Test
    void allocate_drawsFromOneRunningCounterPerOrganizationAndType_whateverTheYear() {
        counterReturns(3L);
        DocumentNumberAllocator allocator = allocator();

        allocator.allocate(DocumentNumberType.JOURNAL_ENTRY, 42L, LocalDate.of(2026, 12, 31));
        allocator.allocate(DocumentNumberType.JOURNAL_ENTRY, 42L, LocalDate.of(2027, 1, 1));
        allocator.allocate(DocumentNumberType.JOURNAL_ENTRY, 42L, LocalDate.of(2027, 4, 1));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate, times(3)).queryForObject(sql.capture(), eq(Long.class),
                args.capture(), args.capture());

        String statement = sql.getValue().toUpperCase();
        assertThat(statement).contains("INSERT INTO DOCUMENT_COUNTER");
        assertThat(statement).contains("ON CONFLICT (ORGANIZATION_ID, DOCUMENT_TYPE)");
        assertThat(statement).contains("DO UPDATE SET LAST_ALLOCATED = DOCUMENT_COUNTER.LAST_ALLOCATED + 1");
        assertThat(statement).contains("RETURNING LAST_ALLOCATED");
        assertThat(statement).doesNotContain("YEAR");
        assertThat(args.getAllValues()).containsExactly(
                42L, "JOURNAL_ENTRY", 42L, "JOURNAL_ENTRY", 42L, "JOURNAL_ENTRY");
    }

    @Test
    void allocateAbove_passesOnePastTheHighestInUseAsTheFloor() {
        counterReturns(51L);

        String number = allocator().allocateAbove(DocumentNumberType.LEAVE_REQUEST, 42L, () -> 50L,
                LocalDate.of(2027, 2, 1));

        assertThat(number).isEqualTo("SCH-LR-0051/2027");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).queryForObject(sql.capture(), eq(Long.class),
                args.capture(), args.capture(), args.capture());
        assertThat(sql.getValue()).contains("greatest(document_counter.last_allocated + 1");
        assertThat(args.getAllValues()).containsExactly(42L, "LEAVE_REQUEST", 51L);
    }

    @Test
    void issue_drawsAProcurementNumberInTheCallersTransaction() {
        counterReturns(1L);

        allocator().issue(DocumentNumberType.PURCHASE_ORDER, 42L);

        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    void issue_drawsAFinanceNumberInATransactionOfItsOwn() {
        counterReturns(5L);

        assertThat(allocator().issue(DocumentNumberType.NCR, 42L)).isEqualTo("SCH-NCR-0005/2026");

        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Gap-free invoices, when they come, are a change of drawing mode on the invoice families. */
    @Test
    void everyFamilyDrawsAsItsTypeSays() {
        // The two GST invoice series are gap-free: drawn in the creating transaction.
        assertThat(DocumentNumberType.INVOICE.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.CALLERS_TRANSACTION);
        assertThat(DocumentNumberType.CONSTRUCTION_INVOICE.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.CALLERS_TRANSACTION);
        // Bills, payments and journal entries may leave gaps.
        assertThat(DocumentNumberType.CONSTRUCTION_PURCHASE_BILL.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.OWN_TRANSACTION);
        assertThat(DocumentNumberType.CONSTRUCTION_EXPENSE_BILL.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.OWN_TRANSACTION);
        assertThat(DocumentNumberType.PAYMENT.getDrawing()).isEqualTo(DocumentNumberType.Drawing.OWN_TRANSACTION);
        assertThat(DocumentNumberType.JOURNAL_ENTRY.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.OWN_TRANSACTION);
        assertThat(DocumentNumberType.PURCHASE_ORDER.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.CALLERS_TRANSACTION);
        assertThat(DocumentNumberType.LEAVE_REQUEST.getDrawing())
                .isEqualTo(DocumentNumberType.Drawing.CALLERS_TRANSACTION);
    }

    @Test
    void allocateInOwnTransaction_restartsOnASerializationAbortAndReturnsTheNextNumber() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(serializationFailure())
                .thenThrow(serializationFailure())
                .thenReturn(9L);

        String number = allocator().allocateInOwnTransaction(DocumentNumberType.INSPECTION, 42L, null);

        assertThat(number).isEqualTo("SCH-INSP-0009/2026");
        verify(jdbcTemplate, times(3)).queryForObject(anyString(), eq(Long.class), any(Object[].class));
        verify(transactionManager, times(3)).getTransaction(any());
    }

    @Test
    void allocateInOwnTransaction_givesUpAfterItsAttemptsWithTheLastAbort() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(serializationFailure());

        DocumentNumberAllocator allocator = allocator();
        assertThatThrownBy(() -> allocator.allocateInOwnTransaction(DocumentNumberType.INSPECTION, 42L, null))
                .isInstanceOf(CannotAcquireLockException.class);
        verify(jdbcTemplate, times(DocumentNumberAllocator.OWN_TRANSACTION_ATTEMPTS))
                .queryForObject(anyString(), eq(Long.class), any(Object[].class));
    }

    @Test
    void anOrganizationWithNoPrefixHasItsDefaultStoredByItsFirstNumber() {
        storedPrefix = null;
        counterReturns(1L);
        when(jdbcTemplate.queryForList(anyString(), eq(String.class))).thenReturn(List.of("SCH"));
        when(jdbcTemplate.update(anyString(), eq("SIN"), eq(42L))).thenReturn(1);

        assertThat(allocator().allocate(DocumentNumberType.PURCHASE_ORDER, 42L, LocalDate.of(2027, 1, 5)))
                .isEqualTo("SIN-PO-0001/2027");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).update(sql.capture(), eq("SIN"), eq(42L));
        assertThat(sql.getValue()).contains("document_number_prefix IS NULL");
    }

    @Test
    void aPrefixStoredMeanwhileIsKeptAndUsed() {
        when(jdbcTemplate.queryForList(anyString(), eq(String.class))).thenReturn(List.of());
        when(jdbcTemplate.update(anyString(), eq("SCH"), eq(42L))).thenReturn(0);
        when(jdbcTemplate.queryForObject(anyString(), eq(String.class), any(Object[].class))).thenReturn("ADM");

        assertThat(allocator().storeDefaultPrefix(42L, "Schreiner Interiors")).isEqualTo("ADM");
    }

    @Test
    void siteDateOf_readsAUtcTimestampOnTheSiteClock() {
        DocumentNumberAllocator allocator = allocator();

        assertThat(allocator.siteDateOf(LocalDateTime.of(2027, 12, 31, 19, 0))).isEqualTo(LocalDate.of(2028, 1, 1));
        assertThat(allocator.siteDateOf(LocalDateTime.of(2027, 12, 31, 18, 0))).isEqualTo(LocalDate.of(2027, 12, 31));
        assertThat(allocator.siteDateOf(null)).isNull();
    }

    @Test
    void allocateInOwnTransaction_doesNotRetryAFailureThatIsNotASerializationAbort() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(new DataIntegrityViolationException("organization does not exist"));

        DocumentNumberAllocator allocator = allocator();
        assertThatThrownBy(() -> allocator.allocateInOwnTransaction(DocumentNumberType.RECEIPT, 42L, null))
                .isInstanceOf(DataIntegrityViolationException.class);
        verify(jdbcTemplate, times(1)).queryForObject(anyString(), eq(Long.class), any(Object[].class));
        verify(transactionManager, atLeastOnce()).getTransaction(any());
    }
}
