package org.tornotron.echno_backend.modules.access.api;

import java.util.List;
import java.util.UUID;
import org.springframework.lang.Nullable;
import org.tornotron.echno_backend.common.enums.OrgRole;

/**
 * The one way a person's roles change, so every rule about it holds whichever screen or endpoint asked.
 * Joins the caller's transaction, and always works in the current tenant.
 *
 * <p>Every change refuses when the caller may not make it: nobody changes their own roles, a caller
 * assigns only what their own roles may assign, and an organization always keeps an administrator.
 * Doing what is already done changes nothing.
 */
public interface AccessRoleAssignments {

    /**
     * Gives the person the role that stands in for this old role, across the organization, made by the
     * system and so outside the caller's rules: the first administrator of a new organization has nobody
     * to be given the role by. An organization still keeps an administrator.
     */
    void assignOrgRoleAsSystem(Long employeeId, OrgRole role);

    /**
     * Gives the person a role, on a project or, with none, across the organization.
     *
     * @throws org.tornotron.echno_backend.common.exception.InvalidRequestException if a role with an old
     *         counterpart is given a project, since the old checks would grant it everywhere.
     */
    void assign(Long employeeId, UUID roleId, @Nullable Long projectId);

    void remove(Long employeeId, UUID roleId, @Nullable Long projectId);

    /**
     * The same, made by the system and so outside the caller's rules: a role an accepted invitation
     * holds, which was checked against its sender's rules when it was sent.
     */
    void assignAsSystem(Long employeeId, UUID roleId, @Nullable Long projectId);

    /**
     * Refuses exactly as {@link #assign} would for this role and project, for a person who has no
     * employee record yet: an invitation is checked when it is sent, by the rules of its sender.
     */
    void checkAssignable(UUID roleId, @Nullable Long projectId);

    /**
     * The roles of the current organization the caller may give, decided by the same rule
     * {@link #checkAssignable} applies, so a form offers exactly what the write accepts. The baseline
     * role is left out: every active employee holds it without being given it. Sorted by name.
     */
    List<AssignableRole> assignableRoles();

    /**
     * A role the caller may give, as a form offers it.
     *
     * @param organizationWideOnly the role stands in for an old role and so holds across the
     *                             organization only: {@link #checkAssignable} refuses it on a project
     */
    record AssignableRole(UUID id, String slug, String name, @Nullable String subtitle,
                          @Nullable String description, boolean organizationWideOnly) {
    }

    /**
     * Refuses when the person is the organization's last active administrator, for a change that takes
     * them out of it some other way, such as a status change or leaving.
     */
    void refuseIfLastAdministrator(Long employeeId);
}
