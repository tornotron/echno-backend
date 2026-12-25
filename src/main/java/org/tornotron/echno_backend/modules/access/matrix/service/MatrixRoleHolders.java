package org.tornotron.echno_backend.modules.access.matrix.service;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;

/**
 * Reads role holders from the assignments. A role counts when it was made from the template of that
 * slug ({@code createdBy} is null), and the assignment, the role and the employee all belong to the
 * organization asked about, which every query names itself so the answer holds outside a request too.
 * Through the persistence context, so a change the caller has not flushed yet is seen.
 */
@Service
public class MatrixRoleHolders implements AccessRoleHolders {

    private static final String HOLDERS = "SELECT DISTINCT a.employeeId FROM AccessEmployeeRole a JOIN a.role r "
            + "JOIN AccessRoleTemplate t ON t.slug = r.slug "
            + "JOIN Employee e ON e.id = a.employeeId ";

    private static final String SAME_ORGANIZATION = "a.organization.id = :organization "
            + "AND r.organization.id = :organization AND e.organization.id = :organization "
            + "AND r.createdBy IS NULL ";

    /** The transaction resource holding the old roles read so far, by organization, then employee. */
    private static final Object OLD_ROLES = new Object();

    /** The same for every role held, by organization, then employee. */
    private static final Object HELD_ROLES = new Object();

    private final EntityManager em;

    public MatrixRoleHolders(EntityManager em) {
        this.em = em;
    }

    @Override
    public List<Long> acrossOrganization(Long organizationId, Collection<String> roles) {
        if (roles.isEmpty()) {
            return List.of();
        }
        return em.createQuery(HOLDERS + "WHERE " + SAME_ORGANIZATION
                        + "AND a.projectId IS NULL AND t.slug IN :roles ORDER BY a.employeeId", Long.class)
                .setParameter("organization", organizationId)
                .setParameter("roles", roles)
                .getResultList();
    }

    @Override
    public List<Long> onProject(Long organizationId, Long projectId, String role) {
        return em.createQuery(HOLDERS + "JOIN e.projects p WHERE " + SAME_ORGANIZATION
                        + "AND p.id = :project AND (a.projectId IS NULL OR a.projectId = :project) "
                        + "AND t.slug = :role ORDER BY a.employeeId", Long.class)
                .setParameter("organization", organizationId)
                .setParameter("project", projectId)
                .setParameter("role", role)
                .getResultList();
    }

    /**
     * Within a transaction, the old roles of the whole organization are read once and kept until it ends,
     * so a page that maps a hundred employees reads them in one query, as the batch-fetched
     * {@code employee_org_roles} collection did. An assignment change in the same transaction forgets
     * them (see {@link #forgetOldRoles}), so a read after it sees the change.
     */
    @Override
    public Set<String> oldRolesOf(Long organizationId, Long employeeId) {
        return perTransaction(OLD_ROLES, organizationId, employeeId, this::oldRoles, Set.of());
    }

    /** Read once per organization in a transaction, as {@link #oldRolesOf} is, and forgotten the same way. */
    @Override
    public List<HeldRole> rolesOf(Long organizationId, Long employeeId) {
        return perTransaction(HELD_ROLES, organizationId, employeeId, this::heldRoles, List.of());
    }

    /** Native, so it reads across every organization whatever filter the session has on. */
    @Override
    public List<Long> usersAcrossEveryOrganization(String role) {
        List<?> users = em.createNativeQuery("""
                        SELECT DISTINCT e.user_id FROM access_employee_role a
                        JOIN access_role r ON r.id = a.role_id AND r.organization_id = a.organization_id
                        JOIN access_role_template t ON t.slug = r.slug
                        JOIN employee e ON e.id = a.employee_id AND e.organization_id = a.organization_id
                        WHERE a.project_id IS NULL AND r.created_by IS NULL AND t.slug = ?1
                        ORDER BY e.user_id
                        """)
                .setParameter(1, role)
                .getResultList();
        return users.stream().map(user -> ((Number) user).longValue()).toList();
    }

    /**
     * Within a transaction, what {@code read} answers for the whole organization is read once and kept
     * until it ends, so a page that maps a hundred employees reads it in one query, as the batch-fetched
     * {@code employee_org_roles} collection did. An assignment change in the same transaction forgets
     * it (see {@link #forgetOldRoles}), so a read after it sees the change. Outside a transaction only the
     * one employee is read.
     */
    private <T> T perTransaction(Object key, Long organizationId, Long employeeId,
                                 BiFunction<Long, Long, Map<Long, T>> read, T none) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return read.apply(organizationId, employeeId).getOrDefault(employeeId, none);
        }
        @SuppressWarnings("unchecked")
        Map<Long, Map<Long, T>> byOrganization =
                (Map<Long, Map<Long, T>>) TransactionSynchronizationManager.getResource(key);
        if (byOrganization == null) {
            byOrganization = new HashMap<>();
            TransactionSynchronizationManager.bindResource(key, byOrganization);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(key);
                }
            });
        }
        return byOrganization.computeIfAbsent(organizationId, organization -> read.apply(organization, null))
                .getOrDefault(employeeId, none);
    }

    /** Drops what this transaction has read, old roles and held roles both, after an assignment changes. */
    static void forgetOldRoles() {
        for (Object key : List.of(OLD_ROLES, HELD_ROLES)) {
            Object read = TransactionSynchronizationManager.getResource(key);
            if (read instanceof Map<?, ?> byOrganization) {
                byOrganization.clear();
            }
        }
    }

    /** The old roles of one employee, or of everyone in the organization when none is named. */
    private Map<Long, Set<String>> oldRoles(Long organizationId, Long employeeId) {
        var query = em.createQuery("SELECT DISTINCT a.employeeId, t.legacyOrgRole FROM AccessEmployeeRole a "
                        + "JOIN a.role r JOIN AccessRoleTemplate t ON t.slug = r.slug "
                        + "JOIN Employee e ON e.id = a.employeeId WHERE " + SAME_ORGANIZATION
                        + (employeeId == null ? "" : "AND a.employeeId = :employee ")
                        + "AND a.projectId IS NULL AND t.legacyOrgRole IS NOT NULL", Object[].class)
                .setParameter("organization", organizationId);
        if (employeeId != null) {
            query.setParameter("employee", employeeId);
        }
        List<Object[]> rows = query.getResultList();
        Map<Long, Set<String>> held = new HashMap<>();
        for (Object[] row : rows) {
            held.computeIfAbsent((Long) row[0], employee -> new HashSet<>()).add((String) row[1]);
        }
        return held;
    }

    /** Every role of one employee, or of everyone in the organization when none is named. */
    private Map<Long, List<HeldRole>> heldRoles(Long organizationId, Long employeeId) {
        var query = em.createQuery("SELECT a.employeeId, r.id, r.name, a.projectId, p.projectName "
                        + "FROM AccessEmployeeRole a JOIN a.role r LEFT JOIN Project p ON p.id = a.projectId "
                        + "WHERE a.organization.id = :organization AND r.organization.id = :organization "
                        + (employeeId == null ? "" : "AND a.employeeId = :employee ")
                        + "ORDER BY r.name, a.projectId NULLS FIRST", Object[].class)
                .setParameter("organization", organizationId);
        if (employeeId != null) {
            query.setParameter("employee", employeeId);
        }
        Map<Long, List<HeldRole>> held = new HashMap<>();
        for (Object[] row : query.getResultList()) {
            held.computeIfAbsent((Long) row[0], employee -> new ArrayList<>())
                    .add(new HeldRole((UUID) row[1], (String) row[2], (Long) row[3], (String) row[4]));
        }
        return held;
    }
}
