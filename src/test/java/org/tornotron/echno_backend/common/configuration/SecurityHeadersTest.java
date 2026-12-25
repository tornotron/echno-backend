package org.tornotron.echno_backend.common.configuration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.tornotron.echno_backend.clientconfig.ClientConfigController;
import org.tornotron.echno_backend.clientconfig.ClientConfigSettings;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The response headers Spring Security writes, through the application's own {@link SecurityConfig}
 * rather than a test chain. The config leaves the header writers at their defaults, so what is held
 * here is those defaults: nosniff, frame denial, no caching of an authenticated response, and HSTS on
 * a request that arrived over HTTPS. They have to be there on every kind of answer: a public route, a
 * refused one, and one a signed-in caller gets.
 *
 * <p>HSTS is written only on a secure request. In a deployment the request reaches the application
 * over plain HTTP from the proxy, and {@code server.forward-headers-strategy=FRAMEWORK} turns the
 * proxy's {@code X-Forwarded-Proto: https} into a secure request, which is what {@code secure(true)}
 * stands in for here.
 */
@WebMvcTest(ClientConfigController.class)
@Import({SecurityConfig.class, JwtAuthConverter.class, ClientConfigSettings.class})
@TestPropertySource(properties = {
        "BACKEND_API_VERSION=v1",
        "keycloak.frontend.client-id=echno-frontend"
})
class SecurityHeadersTest {

    private static final String PUBLIC_ROUTE = "/api/v1/public/client-config";
    private static final String PROTECTED_ROUTE = "/api/v1/user/web";

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;
    @MockitoBean
    private RPTCache rptCache;

    @Test
    void aPublicRouteCarriesTheHeaders() throws Exception {
        mockMvc.perform(overHttps(get(PUBLIC_ROUTE)))
                .andExpect(status().isOk())
                .andExpect(securityHeaders());
    }

    @Test
    void anUnauthenticatedCallerIsRefusedWithTheHeaders() throws Exception {
        mockMvc.perform(overHttps(get(PROTECTED_ROUTE)))
                .andExpect(status().isUnauthorized())
                .andExpect(securityHeaders());
    }

    @Test
    void aSignedInCallerGetsTheHeadersAndNoCaching() throws Exception {
        mockMvc.perform(overHttps(get(PUBLIC_ROUTE))
                        .with(jwt().authorities(new SimpleGrantedAuthority("ORG_MEMBER_7"))))
                .andExpect(status().isOk())
                .andExpect(securityHeaders());

        // The route sets its own Cache-Control, which Spring Security leaves alone. One that does not
        // gets the no-store default; the protected route answers 404 in this slice, after the chain.
        mockMvc.perform(overHttps(get(PROTECTED_ROUTE))
                        .with(jwt().authorities(new SimpleGrantedAuthority("ORG_MEMBER_7"))))
                .andExpect(securityHeaders())
                .andExpect(header().string("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate"));
    }

    @Test
    void hstsIsNotSentOverPlainHttp() throws Exception {
        mockMvc.perform(get(PUBLIC_ROUTE))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("Strict-Transport-Security"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    private static MockHttpServletRequestBuilder overHttps(MockHttpServletRequestBuilder request) {
        return request.secure(true);
    }

    private static ResultMatcher securityHeaders() {
        return ResultMatcher.matchAll(
                header().string("X-Content-Type-Options", "nosniff"),
                header().string("X-Frame-Options", "DENY"),
                header().string("Strict-Transport-Security", "max-age=31536000 ; includeSubDomains"),
                header().string("X-XSS-Protection", "0"));
    }
}
