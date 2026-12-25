package org.tornotron.echno_backend.modules.inspections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.tornotron.echno_backend.common.identity.MachineLogins;
import org.tornotron.echno_backend.common.identity.keycloak.KeycloakMachineLogins;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.modules.inspections.repositories.NcrRepository;
import org.tornotron.echno_backend.modules.inspections.repositories.ReinspectionRepository;
import org.tornotron.echno_backend.modules.inspections.service.InspectionSecurityService;
import org.tornotron.echno_backend.modules.inspections.web.ObservationIntakeController;

/**
 * The machine intake admits a person through the access matrix and a machine through its provider's
 * role subgroup, and nothing reads the old role rows. A person's token that happens to carry the
 * producer group gains nothing from it.
 */
class ObservationIntakeGuardTest {

    private static final long ORG = 5L;
    private static final String GUARD =
            "@access.can('inspections', 'intake-observations') or @inspectionSecurity.isObservationProducerMachine()";

    private final MachineLogins machines = new KeycloakMachineLogins();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void everyIntakeHandlerAsksTheMatrixOrTheProducerMachineCheck() {
        List<Method> handlers = Arrays.stream(ObservationIntakeController.class.getDeclaredMethods())
                .filter(method -> method.isAnnotationPresent(PreAuthorize.class))
                .toList();

        assertThat(handlers).hasSize(4);
        assertThat(handlers).allSatisfy(handler ->
                assertThat(handler.getAnnotation(PreAuthorize.class).value()).as(handler.getName()).isEqualTo(GUARD));
    }

    @Test
    void aServiceAccountInTheProducerSubgroupOfThisOrganizationHoldsTheRole() {
        assertThat(machines.holds(serviceAccount("/org-5", "/org-5/observation-producer"), ORG, "observation-producer"))
                .isTrue();
        assertThat(machines.holds(serviceAccount("org-5/observation-producer"), ORG, "observation-producer")).isTrue();
    }

    @Test
    void aServiceAccountPlacedElsewhereDoesNot() {
        assertThat(machines.holds(serviceAccount("/org-6/observation-producer"), ORG, "observation-producer")).isFalse();
        assertThat(machines.holds(serviceAccount("/org-5/system-admin"), ORG, "observation-producer")).isFalse();
        assertThat(machines.holds(serviceAccount("/org-55/observation-producer"), ORG, "observation-producer")).isFalse();
        assertThat(machines.holds(token("service-account-drone", null), ORG, "observation-producer")).isFalse();
    }

    @Test
    void aPersonsTokenNeverCountsWhateverGroupsItCarries() {
        assertThat(machines.holds(token("ravi", List.of("/org-5/observation-producer")), ORG, "observation-producer"))
                .isFalse();
    }

    @Test
    void theInspectionBeanAsksForTheProducerRoleInTheRequestsOrganization() {
        TenantContext.setCurrentOrgId(ORG);
        signIn(serviceAccount("/org-5/observation-producer"));
        assertThat(security(machines).isObservationProducerMachine()).isTrue();

        TenantContext.setCurrentOrgId(6L);
        assertThat(security(machines).isObservationProducerMachine()).isFalse();
    }

    @Test
    void withNoMachineLoginsOrNoTenantTheAnswerIsNo() {
        signIn(serviceAccount("/org-5/observation-producer"));
        assertThat(security(machines).isObservationProducerMachine()).as("no tenant").isFalse();

        TenantContext.setCurrentOrgId(ORG);
        assertThat(security(null).isObservationProducerMachine()).as("no machine logins").isFalse();
    }

    private static InspectionSecurityService security(MachineLogins machines) {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        if (machines != null) {
            beans.registerSingleton("machineLogins", machines);
        }
        return new InspectionSecurityService(mock(NcrRepository.class), mock(ReinspectionRepository.class),
                beans.getBeanProvider(MachineLogins.class));
    }

    private static void signIn(Jwt token) {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
    }

    private static Jwt serviceAccount(String... groups) {
        return token("service-account-drone-fleet", List.of(groups));
    }

    private static Jwt token(String username, List<String> groups) {
        Jwt.Builder builder = Jwt.withTokenValue("t").header("alg", "RS256").subject("sub-" + username)
                .claim("preferred_username", username)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (groups != null) {
            builder.claims(claims -> claims.putAll(Map.of("groups", groups)));
        }
        return builder.build();
    }
}
