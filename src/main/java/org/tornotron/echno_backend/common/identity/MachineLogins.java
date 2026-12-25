package org.tornotron.echno_backend.common.identity;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Optional: logins made by a program rather than a person. A machine login has no employee record,
 * so the access matrix, which answers through the caller's employee record, gives it nothing. What it
 * may do is decided here instead, from the provider's own record of the machine.
 *
 * <p>Only the Keycloak adapter has machine logins today: a client-credentials service account placed
 * in an organization's group and one of its role subgroups, whose token carries both in
 * {@code groups}. Under WorkOS there is no such login until a machine credential is built, so no
 * bean exists and every check that asks answers no.
 *
 * <p>A person's token never counts here, whatever groups it carries: people get their roles from
 * Echno's tables.
 */
public interface MachineLogins {

    /**
     * Whether the token belongs to a machine login placed in {@code role} for the organization.
     *
     * @param token The caller's token.
     * @param organizationId The organization the request is scoped to.
     * @param role The machine role, for example {@code observation-producer}.
     * @return false for a person's token, or a machine placed in another organization or role.
     */
    boolean holds(Jwt token, Long organizationId, String role);
}
