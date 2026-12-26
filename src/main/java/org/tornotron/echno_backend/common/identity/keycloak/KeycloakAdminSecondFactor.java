package org.tornotron.echno_backend.common.identity.keycloak;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.keycloak.admin.client.Keycloak;
import org.keycloak.admin.client.resource.UserResource;
import org.keycloak.representations.idm.CredentialRepresentation;
import org.keycloak.representations.idm.UserRepresentation;
import org.tornotron.echno_backend.common.identity.AdminSecondFactor;
import org.tornotron.echno_backend.common.identity.ExternalUserId;

/**
 * The second factor Keycloak asks a System Admin for: the {@code CONFIGURE_TOTP} required action, which
 * makes the next sign-in enrol a TOTP app, after which the realm's built-in conditional OTP step asks
 * for a code at every sign-in. The same rule the startup enrolment in {@code KeycloakInitializer} applies
 * to every System Admin, run here for one person as soon as they are given the role.
 */
@Slf4j
class KeycloakAdminSecondFactor implements AdminSecondFactor {

    static final String CONFIGURE_TOTP = "CONFIGURE_TOTP";
    /**
     * The realm role that keeps an account out of the enrolment, given by an operator to scripted staging
     * accounts that sign in without a browser. Named as {@code KeycloakInitializer} names it.
     */
    static final String MFA_EXEMPT_ROLE = "mfa-exempt";

    /** What the enrolment did with one account. */
    enum Outcome { REQUIRED, EXEMPT, ALREADY_ENROLLED, ALREADY_REQUIRED }

    private final KeycloakGroupService groups;

    KeycloakAdminSecondFactor(KeycloakGroupService groups) {
        this.groups = groups;
    }

    @Override
    public void requireEnrolment(ExternalUserId account) {
        try (Keycloak keycloak = groups.adminClient()) {
            Outcome outcome = requireEnrolment(keycloak.realm(groups.realm()).users().get(account.value()));
            log.info("Second factor for System Admin account {}: {}", account.value(), outcome);
        }
    }

    /**
     * Never touches an account holding the exempt role, one that already has an OTP credential (which
     * would force a needless re-enrolment) or one with the action already pending.
     */
    static Outcome requireEnrolment(UserResource account) {
        boolean exempt = account.roles().realmLevel().listEffective().stream()
                .anyMatch(role -> MFA_EXEMPT_ROLE.equals(role.getName()));
        if (exempt) {
            return Outcome.EXEMPT;
        }
        boolean hasOtp = account.credentials().stream()
                .map(CredentialRepresentation::getType)
                .filter(Objects::nonNull)
                .anyMatch(type -> type.equalsIgnoreCase("otp") || type.equalsIgnoreCase("totp")
                        || type.equalsIgnoreCase("hotp"));
        if (hasOtp) {
            return Outcome.ALREADY_ENROLLED;
        }
        UserRepresentation user = account.toRepresentation();
        List<String> actions = user.getRequiredActions() == null
                ? new ArrayList<>() : new ArrayList<>(user.getRequiredActions());
        if (actions.contains(CONFIGURE_TOTP)) {
            return Outcome.ALREADY_REQUIRED;
        }
        actions.add(CONFIGURE_TOTP);
        // Only the required actions are sent. Keycloak leaves a field the update omits as it is, so an
        // email change or lockout landing between the read and this write is not undone by it.
        UserRepresentation update = new UserRepresentation();
        update.setRequiredActions(actions);
        account.update(update);
        return Outcome.REQUIRED;
    }
}
