package org.tornotron.echno_backend.modules.inspections.service;

import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.NcrRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.ReinspectionRepository;

/**
 * Which inspections and non-conformance reports the caller may read, by the project they sit on.
 *
 * <p>An inspection names its project and a report takes the project of the inspection it was raised
 * against; neither names an owner a grant could follow. So {@code inspections} and {@code ncrs} are
 * told apart by project: a grant limited to the projects a person is on, such as the client or
 * owner's, reads those projects only. The read handlers ask this bean about the record they address
 * and narrow their lists to {@link #inspectionsReached()} or {@link #ncrsReached()}. Every other
 * handler keeps a plain guard, which on these areas counts only a grant held across the organization.
 *
 * <p>A record that does not exist in this organization is let through, so the service answers 404
 * rather than a 403 that would say it exists.
 */
@Service("inspectionReads")
public class InspectionReads {

    public static final String INSPECTIONS = "inspections";
    public static final String NCRS = "ncrs";
    private static final String READ = "read";

    private final CallerAccess access;
    private final InspectionRepository inspections;
    private final NcrRepository ncrs;
    private final ReinspectionRepository reinspections;

    public InspectionReads(CallerAccess access, InspectionRepository inspections, NcrRepository ncrs,
                           ReinspectionRepository reinspections) {
        this.access = access;
        this.inspections = inspections;
        this.ncrs = ncrs;
        this.reinspections = reinspections;
    }

    /** The projects whose inspections the caller reads. */
    public ProjectReach inspectionsReached() {
        return access.projectsReached(INSPECTIONS, READ);
    }

    /** The projects whose non-conformance reports the caller reads. */
    public ProjectReach ncrsReached() {
        return access.projectsReached(NCRS, READ);
    }

    /** Whether the caller may read this inspection, its annotations, evidence, report and timeline. */
    @Transactional(readOnly = true)
    public boolean mayReadInspection(UUID inspectionId) {
        if (inspectionId == null) {
            return true;
        }
        Optional<Long> project = inspections.findProjectIdByIdScoped(inspectionId);
        if (project.isPresent()) {
            return access.canOn(project.get(), INSPECTIONS, READ);
        }
        // An inspection on no project is reached only by a read across the organization.
        return !inspections.existsByIdScoped(inspectionId) || access.can(INSPECTIONS, READ);
    }

    /** Whether the caller may read this report, its timeline, report and reinspections. */
    @Transactional(readOnly = true)
    public boolean mayReadNcr(UUID ncrId) {
        return ncrId == null || ncrs.findByIdScoped(ncrId)
                .map(ncr -> inspections.findProjectIdByIdScoped(ncr.getInspectionId())
                        .map(project -> access.canOn(project, NCRS, READ))
                        // A report whose inspection is gone or on no project: a read across the organization.
                        .orElseGet(() -> access.can(NCRS, READ)))
                .orElse(true);
    }

    /** Whether the caller may read this reinspection: an inspection read on its project. */
    @Transactional(readOnly = true)
    public boolean mayReadReinspection(UUID reinspectionId) {
        return reinspectionId == null || reinspections.findByIdScoped(reinspectionId)
                .map(reinspection -> access.canOn(reinspection.getProjectId(), INSPECTIONS, READ))
                .orElse(true);
    }
}
