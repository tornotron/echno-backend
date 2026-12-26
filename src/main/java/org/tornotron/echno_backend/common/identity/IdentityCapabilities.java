package org.tornotron.echno_backend.common.identity;

import java.util.Optional;

/**
 * The optional extras one adapter offers beyond the port. Callers check for an extra here and work
 * without it when it is absent, so a feature only one provider has never widens the port.
 */
public record IdentityCapabilities(Optional<SelfRegistration> selfRegistration,
                                   Optional<OrgRoleGroups> orgRoleGroups,
                                   Optional<SignInEmails> signInEmails,
                                   Optional<AdminSecondFactor> adminSecondFactor) {

    public IdentityCapabilities(Optional<SelfRegistration> selfRegistration, Optional<OrgRoleGroups> orgRoleGroups) {
        this(selfRegistration, orgRoleGroups, Optional.empty(), Optional.empty());
    }

    public IdentityCapabilities(Optional<SelfRegistration> selfRegistration, Optional<OrgRoleGroups> orgRoleGroups,
                                Optional<SignInEmails> signInEmails) {
        this(selfRegistration, orgRoleGroups, signInEmails, Optional.empty());
    }

    public static IdentityCapabilities none() {
        return new IdentityCapabilities(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }
}
