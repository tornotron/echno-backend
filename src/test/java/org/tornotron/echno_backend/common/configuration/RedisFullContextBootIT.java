package org.tornotron.echno_backend.common.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.tornotron.echno_backend.billing.components.RedisSubscriptionCacheBroadcaster;
import org.tornotron.echno_backend.billing.components.SubscriptionCacheBroadcaster;
import org.tornotron.echno_backend.common.controller.KeycloakGroupController;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.IdentityTokenMapper;
import org.tornotron.echno_backend.common.identity.keycloak.KeycloakIdentityProvider;
import org.tornotron.echno_backend.common.identity.keycloak.KeycloakSettingsValidator;
import org.tornotron.echno_backend.common.identity.keycloak.KeycloakTokenMapper;
import org.tornotron.echno_backend.keycloak.KeycloakManagementController;
import org.tornotron.echno_backend.keycloak.KeycloakManagementService;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.modules.access.matrix.catalog.AccessCatalogReader;
import org.tornotron.echno_backend.modules.access.matrix.service.MatrixAccessService;
import org.tornotron.echno_backend.support.AbstractIntegrationTest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boots the whole application context with {@code echno.cache.provider=redis} against a real Redis
 * container, which the narrow {@link RedisDistributedStateIT} does not: that test constructs the
 * redis beans in isolation, so it cannot catch a failure that only appears when the full context
 * wires them alongside everything else.
 *
 * <p>Regression guard for the redis-provider boot: turning the provider on adds a
 * {@code RedisConnectionFactory}, which makes Spring Data Redis's repository auto-configuration
 * activate and register a {@code redisReferenceResolver} bean that depends on the {@code redisTemplate}
 * bean. That bean is absent because {@code RedisAutoConfiguration} is excluded, so the context fails to
 * start unless redis repositories are disabled (see {@code spring.data.redis.repositories.enabled} in
 * application.yml). This test deliberately does not set that property itself: it relies on the
 * application config, so removing the fix there breaks this test.
 *
 * <p>The properties below supply the environment the deployed app receives (object store, keycloak,
 * encryption) so the context reaches the redis wiring instead of failing earlier on an unresolved
 * placeholder. The keycloak initializer is an async {@code ApplicationReadyEvent} listener, so it runs
 * after refresh on another thread and does not affect this context-load assertion.
 *
 * <p>The context is closed after the class, which matters more than it looks. The redis container
 * stops when the class finishes, but a cached Spring context would outlive it and keep its Lettuce
 * connection factory alive, reconnecting to a mapped port that no longer exists. Those reconnect
 * threads are not daemons, so the test JVM never exits and the whole task hangs until CI's timeout
 * kills it. Closing the context here retires the connections with the container that served them.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "echno.cache.provider=redis",
        "BACKEND_API_VERSION=v1",
        "DIGITAL_OCEAN_SPACES_URI=http://localhost:9000",
        "DIGITAL_OCEAN_SPACES_KEY_ID=test",
        "DIGITAL_OCEAN_SPACES_KEY_SECRET=test",
        "DIGITAL_OCEAN_SPACES_BUCKET_NAME=test-bucket",
        "DIGITAL_OCEAN_SPACES_CDN_ENDPOINT=http://localhost:9000",
        "ENCRYPTION_SECRET_KEY=0123456789abcdef0123456789abcdef",
        "KEYCLOAK_BACKEND_ADMIN_EMAIL=admin@test.local",
        "KEYCLOAK_BACKEND_ADMIN_FIRST_NAME=Test",
        "KEYCLOAK_BACKEND_ADMIN_LAST_NAME=Admin",
        "KEYCLOAK_BACKEND_ADMIN_PASSWORD=pw",
        "KEYCLOAK_BACKEND_ADMIN_USERNAME=admin",
        "KEYCLOAK_BACKEND_CLIENT=backend",
        "KEYCLOAK_BACKEND_REDIRECT_URI=http://localhost/*",
        "KEYCLOAK_BACKEND_REDIRECT_URI_APIDOG=http://localhost/webjars/*",
        "KEYCLOAK_BACKEND_SECRET=secret",
        "KEYCLOAK_BACKEND_SERVICE_EMAIL=svc@test.local",
        "KEYCLOAK_BACKEND_SERVICE_FIRST_NAME=Test",
        "KEYCLOAK_BACKEND_SERVICE_LAST_NAME=Service",
        "KEYCLOAK_BACKEND_SERVICE_PASSWORD=pw",
        "KEYCLOAK_BACKEND_SERVICE_USERNAME=svc",
        "KEYCLOAK_BACKEND_WEB_ORIGIN=http://localhost",
        "KEYCLOAK_FRONTEND_CLIENT=frontend",
        "KEYCLOAK_FRONTEND_REDIRECT_URI=http://localhost/*",
        "KEYCLOAK_FRONTEND_WEB_ORIGIN=http://localhost",
        "KEYCLOAK_INITIALIZER_APPLICATION_REALM=echno-realm",
        "KEYCLOAK_INITIALIZER_CLIENT_ID=admin-cli",
        "KEYCLOAK_INITIALIZER_MASTER_REALM=master",
        "KEYCLOAK_INITIALIZER_PASSWORD=pw",
        "KEYCLOAK_INITIALIZER_URL=http://localhost:0",
        "KEYCLOAK_INITIALIZER_USERNAME=admin",
        "SPRING_SECURITY_OAUTH2_CLIENT_PROVIDER_KEYCLOAK_ISSUER_URI=http://localhost:0/realms/echno-realm"
})
@Testcontainers
class RedisFullContextBootIT extends AbstractIntegrationTest {

    @Container
    static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProps(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
    }

    /**
     * Nothing above names a provider, as on both stagings, so all of Keycloak has to be here. The other
     * half, that none of it is there under another provider, is {@code NoKeycloakBootIT}.
     */
    @Test
    void withNoProviderNamedKeycloakIsWhatRuns() {
        assertThat(context.getBean(IdentityProvider.class)).isInstanceOf(KeycloakIdentityProvider.class);
        assertThat(context.getBeansOfType(IdentityTokenMapper.class).values())
                .singleElement().isInstanceOf(KeycloakTokenMapper.class);
        assertThat(context.getBean(JwtDecoder.class)).isInstanceOf(NimbusJwtDecoder.class);
        for (Class<?> keycloakOnly : List.of(KeycloakConfig.class, KeycloakConfigGenerator.class,
                KeycloakInitializer.class, KeycloakAuthorizationService.class, RPTCache.class,
                RPTExchangeFilter.class, KeycloakManagementService.class, KeycloakManagementController.class,
                KeycloakGroupController.class, KeycloakSettingsValidator.class)) {
            assertThat(context.getBeansOfType(keycloakOnly)).as(keycloakOnly.getSimpleName()).hasSize(1);
        }
        assertThat(context.getBean(FilterChainProxy.class).getFilterChains())
                .flatMap(chain -> chain.getFilters())
                .anyMatch(RPTExchangeFilter.class::isInstance);
    }

    /**
     * #1123: the subscription cache broadcaster is wired under the redis provider, and it
     * publishes through the one {@code stringRedisTemplate} bean rather than a template of its own.
     */
    @Test
    void theSubscriptionCacheBroadcasterIsWiredOnTheSharedTemplate() {
        assertThat(context.getBeansOfType(SubscriptionCacheBroadcaster.class).values())
                .singleElement().isInstanceOf(RedisSubscriptionCacheBroadcaster.class);
        Object template = ReflectionTestUtils.getField(context.getBean(RedisSubscriptionCacheBroadcaster.class), "redis");
        assertThat(template).isSameAs(context.getBean("stringRedisTemplate", StringRedisTemplate.class));
    }

    @Test
    void theAccessGuardAndEngineAreWired() {
        assertThat(context.getBean("access")).isInstanceOf(AccessGuard.class);
        assertThat(context.getBean(AccessService.class)).isInstanceOf(MatrixAccessService.class);
        assertThat(context.getBean(AccessCatalogReader.class).areas()).isNotEmpty();
    }
}
