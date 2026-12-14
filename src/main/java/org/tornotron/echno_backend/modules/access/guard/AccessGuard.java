package org.tornotron.echno_backend.modules.access.guard;

import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessScope;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;
import org.tornotron.echno_backend.modules.access.api.ScopeAwareArea;
import org.tornotron.echno_backend.modules.access.matrix.catalog.ScopeAwareAreas;

/**
 * The {@code @access} bean {@code @PreAuthorize} expressions ask, in place of the role-name
 * checks:
 * <pre>
 *   &#64;PreAuthorize("&#64;access.can('wbs', 'edit')")
 *   &#64;PreAuthorize("&#64;access.isMember()")
 *   &#64;PreAuthorize("&#64;access.canIn(#id, 'org-admin', 'delete')")
 *   &#64;PreAuthorize("&#64;access.canOn(#projectId, 'wbs', 'read')")
 *   &#64;PreAuthorize("&#64;access.canOnAnyProject('progress', 'read')")
 * </pre>
 * Each answers for the current request's subject and refuses when there is none. {@code canIn}
 * answers in the organization its first argument names, for a handler that addresses an
 * organization by id, which need not be the one the request is for. A malformed area
 * or action also answers false, so a typo in a guard refuses the caller and never becomes a 500;
 * {@code AccessGuardLiteralTest} fails the build on one before it gets that far.
 *
 * <p>Checks on one record, such as whether a client may open this bill, are made in the service
 * with {@link AccessService#check(org.tornotron.echno_backend.modules.access.api.AccessSubject,
 * AccessPermission, org.tornotron.echno_backend.modules.access.api.RecordFacts)}, where the record
 * is at hand; a guard only decides whether the caller may use the area at all.
 */
@Component("access")
@Slf4j
public class AccessGuard implements CallerAccess {

    private final CurrentAccessSubject current;
    private final AccessService access;
    private final Predicate<String> byProject;

    /**
     * The registered areas are looked up when first asked, since the areas' own access classes depend
     * on beans this one is asked from. The registry is a component of this module and present in
     * every application context; a test slice that imports this guard alone has none, and there no
     * area is told apart by project.
     */
    @Autowired
    public AccessGuard(CurrentAccessSubject current, AccessService access, ObjectProvider<ScopeAwareAreas> areas) {
        this(current, access, area -> {
            ScopeAwareAreas registered = areas.getIfAvailable();
            return registered != null && registered.isByProject(area);
        });
    }

    /** With the areas told apart by project named directly. */
    public AccessGuard(CurrentAccessSubject current, AccessService access, Predicate<String> byProject) {
        this.current = current;
        this.access = access;
        this.byProject = byProject;
    }

    /** Whether the caller is an active member of the request's organization. */
    public boolean isMember() {
        return current.resolve().map(access::isActiveMember).orElse(false);
    }

    /**
     * Whether the caller may do {@code action} somewhere in {@code area}.
     *
     * <p>On an area told apart by project ({@link ScopeAwareArea#byProject}) this counts only a grant
     * held across the organization on all records, because a handler guarded this way does not narrow
     * to a project. A project-limited grant counts through {@link #canOn} and
     * {@link #canOnAnyProject} instead.
     */
    @Override
    public boolean can(String area, String action) {
        AccessPermission permission = permission(area, action);
        if (permission == null) {
            return false;
        }
        return current.resolve().map(subject -> holds(subject, permission)).orElse(false);
    }

    /**
     * Whether the caller may do {@code action} in {@code area} on the project {@code projectId} of the
     * request's organization: a grant across the organization on all records, one held on that
     * project, or one limited to the projects the caller is on when they are on this one. For a
     * handler whose path names the project. A null project refuses.
     */
    @Override
    public boolean canOn(Long projectId, String area, String action) {
        AccessPermission permission = permission(area, action);
        if (permission == null || projectId == null) {
            return false;
        }
        return current.resolve()
                .map(subject -> access.check(subject, permission, RecordFacts.of(subject.organizationId(), projectId)))
                .orElse(false);
    }

    /**
     * Whether the caller may do {@code action} in {@code area} on at least one project. For a handler
     * whose service narrows what it returns to {@link #projectsReached}, and refuses a record outside
     * it, so a grant on one project never reaches past that project.
     */
    public boolean canOnAnyProject(String area, String action) {
        return !projectsReached(area, action).isEmpty();
    }

    @Override
    public ProjectReach projectsReached(String area, String action) {
        AccessPermission permission = permission(area, action);
        if (permission == null) {
            return ProjectReach.none();
        }
        return current.resolve()
                .map(subject -> ProjectReach.of(access.filter(subject, permission)))
                .orElse(ProjectReach.none());
    }

    /** The grant a plain guard counts; on an area told apart by project, only across the organization on all records. */
    private boolean holds(AccessSubject subject, AccessPermission permission) {
        if (byProject.test(permission.area())) {
            return access.grantsFor(subject).scopesFor(permission).contains(AccessScope.ALL);
        }
        return access.check(subject, permission);
    }

    private static AccessPermission permission(String area, String action) {
        try {
            return new AccessPermission(area, action);
        } catch (IllegalArgumentException e) {
            log.error("Refusing a guard with a malformed permission: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Whether the caller may do {@code action} somewhere in {@code area} of {@code organizationId}.
     *
     * <p>The same question as {@link #can}, asked in the named organization rather than the
     * request's: the caller is resolved as their membership there, and their grants there decide,
     * with the same rules (an inactive or absent membership refuses, and a project-limited grant
     * counts only in a scope-aware area). The request's organization is pinned to the named one for
     * the check, because the facts are read in transactions the organization filter scopes to it,
     * and restored afterwards. A null organization or a malformed key refuses.
     */
    public boolean canIn(Long organizationId, String area, String action) {
        AccessPermission permission = permission(area, action);
        if (permission == null || organizationId == null) {
            return false;
        }
        return inOrganization(organizationId,
                () -> current.resolve().map(subject -> holds(subject, permission)).orElse(false));
    }

    /** Runs {@code work} with the request's organization pinned to {@code organizationId}, then restores it. */
    private static <T> T inOrganization(Long organizationId, Supplier<T> work) {
        Long previousOrganization = TenantContext.getCurrentOrgId();
        boolean previousBypass = TenantContext.isBypassed();
        String previousUnscopedReason = TenantContext.getUnscopedReason();
        TenantContext.setCurrentOrgId(organizationId);
        TenantContext.setBypass(false);
        TenantContext.clearUnscoped();
        try {
            return work.get();
        } finally {
            TenantContext.clear();
            if (previousOrganization != null) {
                TenantContext.setCurrentOrgId(previousOrganization);
            }
            if (previousBypass) {
                TenantContext.setBypass(true);
            }
            if (previousUnscopedReason != null) {
                TenantContext.declareUnscoped(previousUnscopedReason);
            }
        }
    }
}
