package org.tornotron.echno_backend.pdfGeneration;

import java.util.Optional;
import java.util.Set;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.DocumentsAccess;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.project.ProjectRepository;

/**
 * Which projects the PDF report covers for the caller (#1105). {@code documents:read-reports} is told
 * apart by project, as the rest of the documents area is: a reader across the organization gets the
 * organization's report, and one limited to the projects they are on, such as a client or owner, gets a
 * report on those projects only.
 *
 * <p>Naming a project narrows the report to it. A project outside the caller's reach is refused (403),
 * and one this organization does not hold is reported missing (404) to a reader across the organization.
 */
@Component
public class ReportScope {

    static final String ACTION = "read-reports";

    private final CallerAccess access;
    private final ProjectRepository projects;

    public ReportScope(CallerAccess access, ProjectRepository projects) {
        this.access = access;
        this.projects = projects;
    }

    /**
     * The projects the report covers, or empty for the whole organization.
     *
     * @param projectId the one project asked for, or null for every project the caller reaches
     * @throws AccessDeniedException     if the project named is outside the caller's reach
     * @throws ResourceNotFoundException if the project named is not this organization's
     */
    public Optional<Set<Long>> projects(Long projectId) {
        ProjectReach reach = access.projectsReached(DocumentsAccess.AREA, ACTION);
        if (projectId == null) {
            return reach.everything() ? Optional.empty() : Optional.of(reach.projectIds());
        }
        if (!reach.admits(projectId)) {
            throw new AccessDeniedException("You may not read the report of this project");
        }
        if (!projects.existsByIdAndOrganization_Id(projectId, TenantContext.getCurrentOrgId())) {
            throw new ResourceNotFoundException("Project with ID " + projectId + " was not found");
        }
        return Optional.of(Set.of(projectId));
    }
}
