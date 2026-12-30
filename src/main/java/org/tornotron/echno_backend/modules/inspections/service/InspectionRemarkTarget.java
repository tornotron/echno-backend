package org.tornotron.echno_backend.modules.inspections.service;

import java.util.Comparator;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.spi.ClientRemarkTarget;
import org.tornotron.echno_backend.clientremark.spi.RemarkedItem;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.inspections.domain.Inspection;
import org.tornotron.echno_backend.modules.inspections.repositories.InspectionRepository;

/**
 * Inspections as items a client may leave a remark on. A remark goes to the inspection's inspector,
 * else to a project manager on its project. The caller reads and changes it under {@code inspections}
 * on its project, which is how the client's {@code inspections:read} (assigned projects) reaches it.
 */
@Component
public class InspectionRemarkTarget implements ClientRemarkTarget {

    private final InspectionRepository inspections;
    private final CallerAccess access;
    private final AccessRoleHolders roleHolders;

    public InspectionRemarkTarget(InspectionRepository inspections, CallerAccess access,
                                  AccessRoleHolders roleHolders) {
        this.inspections = inspections;
        this.access = access;
        this.roleHolders = roleHolders;
    }

    @Override
    public ClientRemarkItemType type() {
        return ClientRemarkItemType.INSPECTION;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RemarkedItem> describe(String itemId) {
        UUID id = parse(itemId);
        if (id == null) {
            return Optional.empty();
        }
        return inspections.findByIdScoped(id).map(this::describe);
    }

    private RemarkedItem describe(Inspection inspection) {
        Long projectId = inspection.getProjectId();
        return new RemarkedItem(ClientRemarkItemType.INSPECTION, inspection.getId().toString(), projectId,
                label(inspection), responsible(inspection, projectId),
                reaches(projectId, AccessPermission.READ), reaches(projectId, AccessPermission.EDIT),
                "/users/dashboard/inspections/" + inspection.getId());
    }

    /** On a project through the project; an inspection on none only through a grant across the organization. */
    private boolean reaches(Long projectId, String action) {
        return projectId == null
                ? access.can(InspectionReads.INSPECTIONS, action)
                : access.canOn(projectId, InspectionReads.INSPECTIONS, action);
    }

    private Long responsible(Inspection inspection, Long projectId) {
        if (inspection.getInspectorId() != null) {
            return inspection.getInspectorId();
        }
        Long organizationId = TenantContext.getCurrentOrgId();
        if (projectId == null || organizationId == null) {
            return null;
        }
        return roleHolders.onProject(organizationId, projectId, AccessRoleHolders.PROJECT_MANAGER).stream()
                .min(Comparator.naturalOrder())
                .orElse(null);
    }

    private static String label(Inspection inspection) {
        String number = inspection.getInspectionNumber();
        String title = inspection.getTitle();
        if (number == null || number.isBlank()) {
            return title;
        }
        return title == null || title.isBlank() ? number : number + " " + title;
    }

    private static UUID parse(String itemId) {
        try {
            return itemId == null ? null : UUID.fromString(itemId.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
