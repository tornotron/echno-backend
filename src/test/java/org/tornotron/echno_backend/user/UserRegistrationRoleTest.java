package org.tornotron.echno_backend.user;

import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.user.enums.UserRole;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Sign-up's role is optional, as the API says (#1148): left out, the person is an owner. */
class UserRegistrationRoleTest {

    @Test
    void noRole_isAnOwner() {
        assertThat(UserService.registrationRole(null)).isEqualTo(UserRole.OWNER);
        assertThat(UserService.registrationRole("  ")).isEqualTo(UserRole.OWNER);
    }

    @Test
    void aNamedRole_isKept() {
        assertThat(UserService.registrationRole("EMPLOYEE")).isEqualTo(UserRole.EMPLOYEE);
    }

    @Test
    void anUnknownRole_isRefused() {
        assertThatThrownBy(() -> UserService.registrationRole("WIZARD"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("'WIZARD' is not a valid user role");
    }
}
