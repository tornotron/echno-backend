package org.tornotron.echno_backend.clientremark.service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.ClientRemarkStatus;
import org.tornotron.echno_backend.clientremark.domain.ClientRemark;
import org.tornotron.echno_backend.clientremark.repository.ClientRemarkRepository;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.organization.OrganizationRepository;

/**
 * The one check every staff write to a task, inspection or bill goes through: while the item has a
 * client remark nobody has resolved, the write is refused, naming the remark.
 *
 * <p>The organization decides whether an open remark holds its item
 * ({@code organization.client_remarks_block_changes}, on by default). The remark is looked up first,
 * on its index, and the setting only when there is one, so an item with no open remark costs one
 * indexed read. Resolving a remark never comes through here.
 *
 * <p>{@code ClientRemarkGateRatchetTest} lists the write handlers that must reach this class, so a
 * new write path on one of these items cannot skip it unnoticed.
 *
 * <p>The check passes when there is no tenant in context. Remarks are kept per organization, so
 * without one there is no remark to find; the writes that run that way are the system's own
 * (schedulers, provider webhooks, background jobs), never a staff member's, and holding them would
 * stall work no person can resolve a remark for. A staff write always arrives with its tenant set
 * by the request.
 */
@Component
public class ClientRemarkGate {

    private static final int EXCERPT = 120;

    private final ClientRemarkRepository remarks;
    private final OrganizationRepository organizations;
    private final EmployeeRepository employees;

    public ClientRemarkGate(ClientRemarkRepository remarks, OrganizationRepository organizations,
                            EmployeeRepository employees) {
        this.remarks = remarks;
        this.organizations = organizations;
        this.employees = employees;
    }

    /**
     * Refuses when the item has an open client remark and the organization lets one hold its item.
     *
     * @param type   the kind of item
     * @param itemId its id; a null id (an item not yet saved) passes, as does any write made with no
     *               tenant in context (see the class note)
     * @throws ClientRemarkOpenException when an open remark holds the item
     */
    @Transactional(readOnly = true)
    public void requireNoOpenRemark(ClientRemarkItemType type, Object itemId) {
        Long organizationId = TenantContext.getCurrentOrgId();
        if (organizationId == null || itemId == null) {
            return;
        }
        Optional<ClientRemark> open = remarks
                .findFirstByOrganization_IdAndEntityTypeAndEntityIdAndStatusOrderByCreatedAtAscIdAsc(
                        organizationId, type, itemId.toString(), ClientRemarkStatus.OPEN);
        if (open.isEmpty() || !blocksChanges(organizationId)) {
            return;
        }
        ClientRemark remark = open.get();
        throw new ClientRemarkOpenException(message(organizationId, remark), remark.getId(), type,
                remark.getEntityId());
    }

    /** Whether the organization lets an open remark hold its item; an organization not found holds. */
    public boolean blocksChanges(Long organizationId) {
        return organizations.findClientRemarksBlockChanges(organizationId).orElse(true);
    }

    private String message(Long organizationId, ClientRemark remark) {
        String noun = remark.getEntityType().noun();
        String author = employees.findNamesByIds(organizationId, List.of(remark.getAuthorId())).stream()
                .map(EmployeeRepository.EmployeeName::getEmployeeName)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse("the client");
        return "This " + noun + " has an open client remark from " + author + ": \"" + excerpt(remark.getBody())
                + "\" (remark " + remark.getId() + "). Resolve the remark with a note before changing or "
                + "adding to the " + noun + ".";
    }

    private static String excerpt(String body) {
        String flat = body == null ? "" : body.strip().replaceAll("\\s+", " ");
        return flat.length() <= EXCERPT ? flat : flat.substring(0, EXCERPT - 3) + "...";
    }
}
