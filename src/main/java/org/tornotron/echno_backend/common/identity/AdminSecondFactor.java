package org.tornotron.echno_backend.common.identity;

/**
 * Optional extra: a provider where Echno itself asks a System Admin to set up a second sign-in factor.
 * Only the Keycloak adapter has it, as the required action that makes the next sign-in enrol a TOTP
 * app. Reach it through {@link IdentityProvider#capabilities()}. A provider without it enforces its own
 * sign-in policy, which Echno leaves alone.
 */
public interface AdminSecondFactor {

    /**
     * Has the account set up a second factor at its next sign-in. Changes nothing for an account that
     * already has one, already has the request waiting, or is exempt by the provider's own setting, so
     * asking again is safe.
     *
     * @throws RuntimeException when the provider could not be asked; nothing is changed then.
     */
    void requireEnrolment(ExternalUserId account);
}
