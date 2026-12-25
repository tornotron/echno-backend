package org.tornotron.echno_backend.common.numbering;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * The fiscal year in an entry number turns over at midnight in India on 1 April. At 19:00 UTC on
 * 31 March it is 00:30 on 1 April at the sites, so a number drawn then belongs to the new year
 * (#1109). Read in the JVM's UTC, it would still carry the old one for five and a half hours.
 */
@ExtendWith(MockitoExtension.class)
class EntryNumberGeneratorSiteDateTest {

    @Mock private DocumentSequenceRepository repo;
    @Mock private TenantEntityHelper tenantEntityHelper;
    @InjectMocks private EntryNumberGenerator generator;

    @Test
    void aNumberDrawnJustAfterMidnightOnTheFirstOfAprilInIndia_carriesTheNewFiscalYear() {
        generator.setSiteClock(Clock.fixed(Instant.parse("2026-03-31T19:00:00Z"), ZoneId.of("Asia/Kolkata")));
        when(repo.save(any(DocumentSequence.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(generator.next("JE")).isEqualTo("JE-2027-000001");
    }

    @Test
    void aNumberDrawnLateOnTheThirtyFirstOfMarchInIndia_carriesTheOldFiscalYear() {
        generator.setSiteClock(Clock.fixed(Instant.parse("2026-03-31T18:00:00Z"), ZoneId.of("Asia/Kolkata")));
        when(repo.save(any(DocumentSequence.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThat(generator.next("JE")).isEqualTo("JE-2026-000001");
    }
}
