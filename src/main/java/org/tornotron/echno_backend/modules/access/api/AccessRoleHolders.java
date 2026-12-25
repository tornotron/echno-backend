package org.tornotron.echno_backend.modules.access.api;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.lang.Nullable;

/**
 * Who holds a starting role, for the few places that name a role on purpose instead of asking for a
 * permission: the tier a leave policy routes to, the people a store's notices go to, the approver of a
 * punch outside the fence, and the manager listings. It also answers the old organization roles a
 * person holds, for the {@code orgRoles} field clients still read.
 *
 * <p>A role here is one the organization was given from a template, named by the template's slug. A
 * role the organization made itself never counts, whatever it is called or holds. Answers are in
 * employee id order and do not look at the employee's status, as the role lists they replace did not.
 *
 * <p>It also answers every role a person holds, starting or made by the organization, for the employee
 * read, and the users who hold a starting role in any organization, for the identity provider's
 * second-factor enrolment.
 */
public interface AccessRoleHolders {

    String SYSTEM_ADMIN = "system-admin";
    String ORG_MANAGER = "org-manager";
    String HR_ADMIN = "hr-admin";
    String PROJECT_MANAGER = "project-manager";
    String STORE_KEEPER = "store-keeper";

    /**
     * One role a person holds, as the Roles and Permissions screen names it.
     *
     * @param roleId      the role
     * @param name        its display name
     * @param projectId   the project it holds on; null when it holds across the organization
     * @param projectName that project's name; null when it holds across the organization
     */
    record HeldRole(UUID roleId, String name, @Nullable Long projectId, @Nullable String projectName) {
    }

    /**
     * The employees of the organization who hold one of these starting roles across it.
     *
     * @param organizationId the organization the employees and their roles belong to
     * @param roles template slugs; empty answers empty
     */
    List<Long> acrossOrganization(Long organizationId, Collection<String> roles);

    /**
     * The members of the project (on its employee list) who hold this starting role, across the
     * organization or on that project.
     *
     * @param organizationId the organization the employees and their roles belong to
     * @param projectId the project whose employee list they must be on
     * @param role a template slug
     */
    List<Long> onProject(Long organizationId, Long projectId, String role);

    /**
     * The old organization roles the employee holds, by their old names ({@code project-manager}), through
     * the starting roles that stand in for one, across the organization. Exactly what
     * {@code employee_org_roles} has recorded for them while the old roles are kept in step.
     *
     * @param organizationId the organization the employee and their roles belong to
     * @param employeeId the employee
     */
    Set<String> oldRolesOf(Long organizationId, Long employeeId);

    /**
     * Every role the employee holds, made from a template or by the organization, on a project or across
     * it, by role name and then project. Read the way {@link #oldRolesOf} is, once per organization in a
     * transaction.
     *
     * @param organizationId the organization the employee and their roles belong to
     * @param employeeId the employee
     */
    List<HeldRole> rolesOf(Long organizationId, Long employeeId);

    /**
     * The users who hold this starting role across their organization, in any organization, in user id
     * order. Reads every organization, so it needs no tenant; it does not look at the employee's status.
     *
     * @param role a template slug
     */
    List<Long> usersAcrossEveryOrganization(String role);
}
