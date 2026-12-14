package org.tornotron.echno_backend.modules.inspections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.inspections.domain.Ncr;
import org.tornotron.echno_backend.modules.inspections.domain.Reinspection;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.NcrRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.ReinspectionRepository;
import org.tornotron.echno_backend.modules.inspections.service.InspectionReads;

/**
 * A read of one inspection, report or reinspection is decided on the project the record sits on;
 * a record this organization does not hold passes, so the service answers 404.
 */
class InspectionReadsTest {

    private static final UUID INSPECTION = UUID.randomUUID();
    private static final UUID NCR = UUID.randomUUID();
    private static final UUID REINSPECTION = UUID.randomUUID();
    private static final Long THEIRS = 3L;
    private static final Long ANOTHER = 4L;

    private final CallerAccess access = mock(CallerAccess.class);
    private final InspectionRepository inspections = mock(InspectionRepository.class);
    private final NcrRepository ncrs = mock(NcrRepository.class);
    private final ReinspectionRepository reinspections = mock(ReinspectionRepository.class);
    private final InspectionReads reads = new InspectionReads(access, inspections, ncrs, reinspections);

    @BeforeEach
    void theCallerReadsOneProject() {
        when(access.canOn(THEIRS, "inspections", "read")).thenReturn(true);
        when(access.canOn(THEIRS, "ncrs", "read")).thenReturn(true);
    }

    @Test
    void anInspectionIsReadOnItsProject() {
        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.of(THEIRS));
        assertThat(reads.mayReadInspection(INSPECTION)).isTrue();

        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.of(ANOTHER));
        assertThat(reads.mayReadInspection(INSPECTION)).isFalse();
    }

    @Test
    void anInspectionOnNoProjectNeedsAReadAcrossTheOrganization() {
        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.empty());
        when(inspections.existsByIdScoped(INSPECTION)).thenReturn(true);

        assertThat(reads.mayReadInspection(INSPECTION)).isFalse();
        when(access.can("inspections", "read")).thenReturn(true);
        assertThat(reads.mayReadInspection(INSPECTION)).isTrue();
    }

    @Test
    void aReportIsReadOnTheProjectOfItsInspection() {
        Ncr ncr = new Ncr();
        ncr.setInspectionId(INSPECTION);
        when(ncrs.findByIdScoped(NCR)).thenReturn(Optional.of(ncr));

        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.of(THEIRS));
        assertThat(reads.mayReadNcr(NCR)).isTrue();

        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.of(ANOTHER));
        assertThat(reads.mayReadNcr(NCR)).isFalse();
    }

    @Test
    void aReportWhoseInspectionIsGoneNeedsAReadAcrossTheOrganization() {
        Ncr ncr = new Ncr();
        ncr.setInspectionId(INSPECTION);
        when(ncrs.findByIdScoped(NCR)).thenReturn(Optional.of(ncr));
        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.empty());

        assertThat(reads.mayReadNcr(NCR)).isFalse();
        when(access.can("ncrs", "read")).thenReturn(true);
        assertThat(reads.mayReadNcr(NCR)).isTrue();
    }

    @Test
    void aReinspectionIsReadOnItsProject() {
        Reinspection reinspection = new Reinspection();
        reinspection.setProjectId(THEIRS);
        when(reinspections.findByIdScoped(REINSPECTION)).thenReturn(Optional.of(reinspection));
        assertThat(reads.mayReadReinspection(REINSPECTION)).isTrue();

        reinspection.setProjectId(ANOTHER);
        assertThat(reads.mayReadReinspection(REINSPECTION)).isFalse();
    }

    @Test
    void aRecordThisOrganizationDoesNotHoldPassesSoTheServiceAnswersMissing() {
        when(inspections.findProjectIdByIdScoped(INSPECTION)).thenReturn(Optional.empty());
        when(ncrs.findByIdScoped(NCR)).thenReturn(Optional.empty());
        when(reinspections.findByIdScoped(REINSPECTION)).thenReturn(Optional.empty());

        assertThat(reads.mayReadInspection(INSPECTION)).isTrue();
        assertThat(reads.mayReadNcr(NCR)).isTrue();
        assertThat(reads.mayReadReinspection(REINSPECTION)).isTrue();
    }
}
