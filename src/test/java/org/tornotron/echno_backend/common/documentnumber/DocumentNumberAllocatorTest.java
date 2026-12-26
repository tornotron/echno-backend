package org.tornotron.echno_backend.common.documentnumber;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the shape of the allocation: the number the caller gets back, and the one
 * statement it is allowed to take to get there. The concurrency behaviour that statement buys
 * is proven against a real database in {@link DocumentNumberAllocatorConcurrencyIT}.
 */
@ExtendWith(MockitoExtension.class)
class DocumentNumberAllocatorTest {

    private static final String ZONE = "Asia/Kolkata";

    private static final ZoneId IST = ZoneId.of(ZONE);

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private PlatformTransactionManager transactionManager;

    private int currentYear() {
        return LocalDate.now(IST).getYear();
    }

    private DocumentNumberAllocator allocatorAt(Clock clock) {
        DocumentNumberAllocator allocator = new DocumentNumberAllocator(jdbcTemplate, transactionManager);
        allocator.setSiteClock(clock);
        return allocator;
    }

    private DocumentNumberAllocator allocatorInZone(String zone) {
        return allocatorAt(Clock.system(ZoneId.of(zone)));
    }

    private static Clock at(String instant) {
        return Clock.fixed(Instant.parse(instant), IST);
    }

    /** A serialization abort as the driver reports it, wrapped the way Spring translates it. */
    private static RuntimeException serializationFailure() {
        return new CannotAcquireLockException("restart transaction",
                new SQLException("restart transaction: TransactionRetryWithProtoRefreshError", "40001"));
    }

    @Test
    void allocate_formatsThePrefixYearAndPaddedSequence() {
        DocumentNumberAllocator allocator = allocatorInZone(ZONE);
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenReturn(7L);

        assertThat(allocator.allocate(DocumentNumberType.PURCHASE_ORDER, 42L))
                .isEqualTo("PO-" + currentYear() + "-000007");
    }

    @Test
    void allocate_padsToSixDigitsButDoesNotTruncateBeyondThem() {
        DocumentNumberAllocator allocator = allocatorInZone(ZONE);
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenReturn(1234567L);

        assertThat(allocator.allocate(DocumentNumberType.SITE_TRANSFER, 42L))
                .isEqualTo("TRF-" + currentYear() + "-1234567");
    }

    @Test
    void allocate_usesEachTypesOwnPrefix() {
        DocumentNumberAllocator allocator = allocatorInZone(ZONE);
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);

        assertThat(allocator.allocate(DocumentNumberType.INDENT, 1L)).startsWith("IND-");
        assertThat(allocator.allocate(DocumentNumberType.GOODS_RECEIVED_NOTE, 1L)).startsWith("GRN-");
    }

    /**
     * The counter has to be read and written by one statement. Two statements, however they are
     * ordered, let two transactions read the same value before either writes, which is the fault
     * this whole change exists to remove.
     */
    @Test
    void allocate_readsAndWritesTheCounterInASingleUpsert() {
        DocumentNumberAllocator allocator = allocatorInZone(ZONE);
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenReturn(3L);

        allocator.allocate(DocumentNumberType.PURCHASE_ORDER, 42L);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).queryForObject(sql.capture(), eq(Long.class),
                args.capture(), args.capture(), args.capture());

        String statement = sql.getValue().toUpperCase();
        assertThat(statement).contains("INSERT INTO DOCUMENT_NUMBER_SEQUENCE");
        assertThat(statement).contains("ON CONFLICT");
        assertThat(statement).contains("DO UPDATE SET LAST_ALLOCATED = DOCUMENT_NUMBER_SEQUENCE.LAST_ALLOCATED + 1");
        assertThat(statement).contains("RETURNING LAST_ALLOCATED");

        assertThat(args.getAllValues())
                .containsExactly(42L, DocumentNumberType.PURCHASE_ORDER.name(), currentYear());
    }

    @Test
    void allocate_readsTheYearOnTheSiteClockNotTheContainers() {
        // A zone whose calendar date is a day ahead of UTC for part of every day. The assertion
        // is that the allocator asks the zone rather than the JVM default, which on the servers
        // is UTC.
        String zone = "Pacific/Kiritimati";
        DocumentNumberAllocator allocator = allocatorInZone(zone);
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);

        allocator.allocate(DocumentNumberType.PURCHASE_ORDER, 42L);

        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).queryForObject(anyString(), eq(Long.class),
                args.capture(), args.capture(), args.capture());
        assertThat(args.getAllValues().get(2)).isEqualTo(LocalDate.now(ZoneId.of(zone)).getYear());
    }

    /**
     * The fiscal year turns over at midnight in India on 1 April. At 19:00 UTC on 31 March it is
     * 00:30 on 1 April at the sites, so a number drawn then belongs to the new year (#1109). Read
     * in the JVM's UTC it would still carry the old one for five and a half hours.
     */
    @Test
    void fiscalFamily_justAfterMidnightOnTheFirstOfAprilInIndia_carriesTheNewFiscalYear() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);

        String number = allocatorAt(at("2026-03-31T19:00:00Z")).allocate(DocumentNumberType.JOURNAL_ENTRY, 42L);

        assertThat(number).isEqualTo("JE-2027-000001");
        assertCounterYear(2027);
    }

    @Test
    void fiscalFamily_lateOnTheThirtyFirstOfMarchInIndia_carriesTheOldFiscalYear() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);

        String number = allocatorAt(at("2026-03-31T18:00:00Z")).allocate(DocumentNumberType.JOURNAL_ENTRY, 42L);

        assertThat(number).isEqualTo("JE-2026-000001");
        assertCounterYear(2026);
    }

    @Test
    void fiscalFamily_inDecember_carriesTheYearTheFiscalYearEndsIn() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(12L);

        assertThat(allocatorAt(at("2026-12-26T06:00:00Z")).allocate(DocumentNumberType.INVOICE, 42L))
                .isEqualTo("INV-2027-000012");
    }

    /** The calendar families turn over at midnight in India on 1 January, not at midnight UTC. */
    @Test
    void calendarFamily_justAfterMidnightOnTheFirstOfJanuaryInIndia_carriesTheNewYear() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);

        String number = allocatorAt(at("2026-12-31T18:45:00Z")).allocate(DocumentNumberType.PURCHASE_ORDER, 42L);

        assertThat(number).isEqualTo("PO-2027-000001");
        assertCounterYear(2027);
    }

    @Test
    void calendarFamily_lateOnTheThirtyFirstOfDecemberInIndia_carriesTheOldYear() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);

        assertThat(allocatorAt(at("2026-12-31T18:15:00Z")).allocate(DocumentNumberType.PURCHASE_ORDER, 42L))
                .isEqualTo("PO-2026-000001");
    }

    /** Every family keeps the prefix it printed before it moved onto this allocator. */
    @Test
    void movedFamilies_keepThePrefixTheOldCounterPrinted() {
        assertThat(DocumentNumberType.INSPECTION.getPrefix()).isEqualTo("INSP");
        assertThat(DocumentNumberType.NCR.getPrefix()).isEqualTo("NCR");
        assertThat(DocumentNumberType.INVOICE.getPrefix()).isEqualTo("INV");
        assertThat(DocumentNumberType.PAYMENT.getPrefix()).isEqualTo("PAY");
        assertThat(DocumentNumberType.JOURNAL_ENTRY.getPrefix()).isEqualTo("JE");
        assertThat(DocumentNumberType.CONSTRUCTION_INVOICE.getPrefix()).isEqualTo("CINV");
        assertThat(DocumentNumberType.CONSTRUCTION_PAYMENT.getPrefix()).isEqualTo("CPMT");
        assertThat(DocumentNumberType.EXPENSE.getPrefix()).isEqualTo("EXP");
        assertThat(DocumentNumberType.RECEIPT.getPrefix()).isEqualTo("RCP");
    }

    @Test
    void allocateInOwnTransaction_opensANewTransactionRatherThanJoiningTheCallers() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(5L);

        allocatorAt(at("2026-12-26T06:00:00Z")).allocateInOwnTransaction(DocumentNumberType.NCR, 42L);

        ArgumentCaptor<TransactionDefinition> definition = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transactionManager).getTransaction(definition.capture());
        assertThat(definition.getValue().getPropagationBehavior())
                .isEqualTo(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Test
    void allocateInOwnTransaction_restartsOnASerializationAbortAndReturnsTheNextNumber() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(serializationFailure())
                .thenThrow(serializationFailure())
                .thenReturn(9L);

        String number = allocatorAt(at("2026-12-26T06:00:00Z"))
                .allocateInOwnTransaction(DocumentNumberType.INSPECTION, 42L);

        assertThat(number).isEqualTo("INSP-2027-000009");
        verify(jdbcTemplate, times(3)).queryForObject(anyString(), eq(Long.class), any(Object[].class));
        verify(transactionManager, times(3)).getTransaction(any());
    }

    @Test
    void allocateInOwnTransaction_givesUpAfterItsAttemptsWithTheLastAbort() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(serializationFailure());

        DocumentNumberAllocator allocator = allocatorAt(at("2026-12-26T06:00:00Z"));
        assertThatThrownBy(() -> allocator.allocateInOwnTransaction(DocumentNumberType.INSPECTION, 42L))
                .isInstanceOf(CannotAcquireLockException.class);
        verify(jdbcTemplate, times(DocumentNumberAllocator.OWN_TRANSACTION_ATTEMPTS))
                .queryForObject(anyString(), eq(Long.class), any(Object[].class));
    }

    @Test
    void allocateInOwnTransaction_doesNotRetryAFailureThatIsNotASerializationAbort() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Long.class), any(Object[].class)))
                .thenThrow(new DataIntegrityViolationException("organization does not exist"));

        DocumentNumberAllocator allocator = allocatorAt(at("2026-12-26T06:00:00Z"));
        assertThatThrownBy(() -> allocator.allocateInOwnTransaction(DocumentNumberType.RECEIPT, 42L))
                .isInstanceOf(DataIntegrityViolationException.class);
        verify(jdbcTemplate, times(1)).queryForObject(anyString(), eq(Long.class), any(Object[].class));
        verify(transactionManager, atLeastOnce()).getTransaction(any());
    }

    private void assertCounterYear(int year) {
        ArgumentCaptor<Object> args = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).queryForObject(anyString(), eq(Long.class),
                args.capture(), args.capture(), args.capture());
        assertThat(args.getAllValues().get(2)).isEqualTo(year);
    }
}
