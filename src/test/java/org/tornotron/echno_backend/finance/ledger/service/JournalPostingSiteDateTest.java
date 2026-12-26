package org.tornotron.echno_backend.finance.ledger.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.exception.InvalidJournalException;
import org.tornotron.echno_backend.common.exception.UnbalancedEntryException;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.documentnumber.DocumentNumberAllocator;
import org.tornotron.echno_backend.finance.ledger.dtos.PostJournalRequest;
import org.tornotron.echno_backend.finance.ledger.mapper.JournalEntryMapper;
import org.tornotron.echno_backend.finance.ledger.repositories.AccountRepository;
import org.tornotron.echno_backend.finance.ledger.repositories.JournalEntryRepository;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The "not in the future" check on a journal entry compares the entry date with today at the
 * sites. At 23:00 UTC on 25 December it is already 04:30 on 26 December in India, so an entry
 * dated the 26th is dated today and must pass the date check, and one dated the 27th must not
 * (#1109). Before the site clock, the check read the JVM's UTC date and refused the 26th.
 */
@ExtendWith(MockitoExtension.class)
class JournalPostingSiteDateTest {

    private static final Clock LATE_EVENING_UTC =
            Clock.fixed(Instant.parse("2026-12-25T23:00:00Z"), ZoneId.of("Asia/Kolkata"));

    @Mock private JournalEntryRepository journalRepo;
    @Mock private AccountRepository accountRepo;
    @Mock private DocumentNumberAllocator numberGen;
    @Mock private JournalEntryMapper mapper;
    @Mock private TenantEntityHelper tenantEntityHelper;

    private JournalPostingService service;

    @BeforeEach
    void setUp() {
        service = new JournalPostingService(journalRepo, accountRepo, numberGen, mapper, tenantEntityHelper);
        service.setSiteClock(LATE_EVENING_UTC);
    }

    /** Unbalanced on purpose: the balance check runs after the date check, so reaching it proves the date passed. */
    private static PostJournalRequest unbalancedEntryDated(LocalDate date) {
        return new PostJournalRequest(date, "Site date check", null, List.of(
                new PostJournalRequest.LineRequest(UUID.randomUUID(), new BigDecimal("100.00"), BigDecimal.ZERO, null),
                new PostJournalRequest.LineRequest(UUID.randomUUID(), BigDecimal.ZERO, new BigDecimal("90.00"), null)));
    }

    @Test
    void anEntryDatedTodayInIndia_passesTheDateCheck_whileUtcIsStillOnTheDayBefore() {
        assertThatThrownBy(() -> service.postInternal(unbalancedEntryDated(LocalDate.of(2026, 12, 26)), null, null))
                .isInstanceOf(UnbalancedEntryException.class);
    }

    @Test
    void anEntryDatedTomorrowInIndia_isStillRefusedAsFutureDated() {
        assertThatThrownBy(() -> service.postInternal(unbalancedEntryDated(LocalDate.of(2026, 12, 27)), null, null))
                .isInstanceOf(InvalidJournalException.class)
                .hasMessageContaining("cannot be in the future");
    }
}
