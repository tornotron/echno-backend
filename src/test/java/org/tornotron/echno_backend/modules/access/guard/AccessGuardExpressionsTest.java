package org.tornotron.echno_backend.modules.access.guard;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

/** Reading the permissions out of a guard, and telling a malformed one apart. */
class AccessGuardExpressionsTest {

    @Test
    void readsEveryLiteralInAnExpression() {
        AccessGuardExpressions.Parsed parsed = AccessGuardExpressions.parse(
                "@access.can('wbs', 'edit') or @access.can( 'finance','read' )");

        assertThat(parsed.malformed()).isEmpty();
        assertThat(parsed.permissions())
                .containsExactly(AccessPermission.of("wbs:edit"), AccessPermission.of("finance:read"));
    }

    @Test
    void otherGuardsNameNoPermission() {
        AccessGuardExpressions.Parsed parsed = AccessGuardExpressions.parse(
                "hasAuthority('finance:read') or @access.isMember() or @orgSecurity.hasAnyOrgRoleForCurrentTenant('x')");

        assertThat(parsed.permissions()).isEmpty();
        assertThat(parsed.malformed()).isEmpty();
    }

    @Test
    void readsTheLiteralsAfterCanInsOrganization() {
        AccessGuardExpressions.Parsed parsed = AccessGuardExpressions.parse(
                "@access.canIn(#id, 'org-admin', 'delete') or @access.can('wbs', 'read')");

        assertThat(parsed.permissions()).containsExactlyInAnyOrder(
                AccessPermission.of("org-admin:delete"), AccessPermission.of("wbs:read"));
        assertThat(parsed.malformed()).isEmpty();
    }

    @Test
    void readsTheLiteralsOfTheProjectGuards() {
        AccessGuardExpressions.Parsed parsed = AccessGuardExpressions.parse(
                "@access.canOn(#projectId, 'wbs', 'read') or @access.canOnAnyProject('progress', 'read')");

        assertThat(parsed.permissions()).containsExactlyInAnyOrder(
                AccessPermission.of("wbs:read"), AccessPermission.of("progress:read"));
        assertThat(parsed.malformed()).isEmpty();
    }

    @Test
    void aProjectGuardWithoutItsProjectOrWithABadKeyIsMalformed() {
        assertThat(AccessGuardExpressions.parse("@access.canOn('wbs', 'read')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.canOn(#projectId, 'Wbs', 'read')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.canOnAnyProject(#projectId, 'wbs', 'read')").malformed())
                .hasSize(1);
    }

    @Test
    void aCanInWithoutItsOrganizationOrWithABadKeyIsMalformed() {
        assertThat(AccessGuardExpressions.parse("@access.canIn('org-admin', 'delete')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.canIn(#id, 'Org', 'delete')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.canIn(#id, 'org-admin')").malformed()).hasSize(1);
    }

    @Test
    void aBadKeyOrANonLiteralArgumentIsMalformed() {
        assertThat(AccessGuardExpressions.parse("@access.can('Finance', 'read')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.can('finance', 'read:all')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.can('finance')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.can(#area, 'read')").malformed()).hasSize(1);
        assertThat(AccessGuardExpressions.parse("@access.can()").malformed()).hasSize(1);
    }
}
