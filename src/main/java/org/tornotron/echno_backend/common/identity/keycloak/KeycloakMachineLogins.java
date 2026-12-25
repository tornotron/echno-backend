package org.tornotron.echno_backend.common.identity.keycloak;

import java.util.List;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.identity.ConditionalOnKeycloak;
import org.tornotron.echno_backend.common.identity.MachineLogins;

/**
 * Keycloak's machine logins: service accounts. Keycloak names a client's service-account user
 * {@code service-account-<client id>}, which is what its client-credentials token carries in
 * {@code preferred_username}, and an administrator places that user in {@code /org-{id}} and the
 * role subgroup {@code /org-{id}/{role}} as they would a person. The token's {@code groups} claim is
 * read as it stands; nothing in Echno's tables is consulted, since a machine has no row there.
 */
@Component
@ConditionalOnKeycloak
public class KeycloakMachineLogins implements MachineLogins {

    private static final String SERVICE_ACCOUNT_PREFIX = "service-account-";
    private static final String GROUPS_CLAIM = "groups";

    @Override
    public boolean holds(Jwt token, Long organizationId, String role) {
        if (token == null || organizationId == null || role == null || !isMachineLogin(token)) {
            return false;
        }
        List<String> groups = token.getClaimAsStringList(GROUPS_CLAIM);
        if (groups == null) {
            return false;
        }
        String wanted = KeycloakIdentityProvider.GROUP_PREFIX + organizationId + "/" + role;
        return groups.stream()
                .map(group -> group.startsWith("/") ? group.substring(1) : group)
                .anyMatch(wanted::equals);
    }

    /** Whether the token is a service account's rather than a person's. */
    static boolean isMachineLogin(Jwt token) {
        String username = token.getClaimAsString("preferred_username");
        return username != null && username.startsWith(SERVICE_ACCOUNT_PREFIX);
    }
}
