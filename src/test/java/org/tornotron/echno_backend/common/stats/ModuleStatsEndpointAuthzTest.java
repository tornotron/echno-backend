package org.tornotron.echno_backend.common.stats;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.indent.IndentControllerWeb;
import org.tornotron.echno_backend.indent.IndentService;
import org.tornotron.echno_backend.indent.IndentStatsService;
import org.tornotron.echno_backend.labour.LabourController;
import org.tornotron.echno_backend.labour.LabourControllerWeb;
import org.tornotron.echno_backend.labour.LabourService;
import org.tornotron.echno_backend.labour.LabourStatsService;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrderControllerWeb;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrderService;
import org.tornotron.echno_backend.purchaseOrder.PurchaseOrderStatsService;
import org.tornotron.echno_backend.subcontract.SubContractController;
import org.tornotron.echno_backend.subcontract.SubContractControllerWeb;
import org.tornotron.echno_backend.subcontract.SubContractService;
import org.tornotron.echno_backend.subcontract.SubContractStatsService;
import org.tornotron.echno_backend.vendor.VendorControllerWeb;
import org.tornotron.echno_backend.vendor.VendorService;
import org.tornotron.echno_backend.vendor.VendorStatsService;
import org.tornotron.echno_backend.vendor.VendorSummaryService;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The module figures added for #1130 are guarded by the same read permission as each module's
 * listing: the exact key admits, and a caller holding anything else is refused. {@code @access} is
 * mocked to answer true for one area:action key only, so a guard asking for any other key answers
 * 403. Which records the figures cover is in {@code ModuleStatsIT}.
 */
@WebMvcTest({IndentControllerWeb.class, PurchaseOrderControllerWeb.class, LabourControllerWeb.class,
        LabourController.class, SubContractControllerWeb.class, SubContractController.class, VendorControllerWeb.class})
@Import(ModuleStatsEndpointAuthzTest.TestSecurityConfig.class)
class ModuleStatsEndpointAuthzTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    @MockitoBean
    private IndentService indentService;
    @MockitoBean
    private IndentStatsService indentStatsService;
    @MockitoBean
    private PurchaseOrderService purchaseOrderService;
    @MockitoBean
    private PurchaseOrderStatsService purchaseOrderStatsService;
    @MockitoBean
    private LabourService labourService;
    @MockitoBean
    private LabourStatsService labourStatsService;
    @MockitoBean
    private SubContractService subContractService;
    @MockitoBean
    private SubContractStatsService subContractStatsService;
    @MockitoBean
    private VendorService vendorService;
    @MockitoBean
    private VendorSummaryService vendorSummaryService;
    @MockitoBean
    private VendorStatsService vendorStatsService;

    @ParameterizedTest(name = "{0} admits {1}:read")
    @CsvSource({
            "/api/v1/indents/web/stats, indents",
            "/api/v1/purchase-orders/web/stats, purchase-orders",
            "/api/v1/labour/web/stats, labour",
            "/api/v1/labour/stats, labour",
            "/api/v1/sub-contracts/web/stats, construction",
            "/api/v1/sub-contracts/stats, construction",
            "/api/v1/vendors/web/stats, vendors"
    })
    void theListingsReadPermissionAdmits(String path, String area) throws Exception {
        when(access.can(area, "read")).thenReturn(true);

        mockMvc.perform(get(path).with(jwt())).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "{0} refuses a caller without {1}:read")
    @CsvSource({
            "/api/v1/indents/web/stats, indents",
            "/api/v1/purchase-orders/web/stats, purchase-orders",
            "/api/v1/labour/web/stats, labour",
            "/api/v1/labour/stats, labour",
            "/api/v1/sub-contracts/web/stats, construction",
            "/api/v1/sub-contracts/stats, construction",
            "/api/v1/vendors/web/stats, vendors"
    })
    void aCallerWithoutTheReadIsRefused(String path, String area) throws Exception {
        // Every other permission of the area, and reads of the other areas, still refuse.
        when(access.can(area, "create")).thenReturn(true);
        when(access.can(area, "edit")).thenReturn(true);
        when(access.can("projects", "read")).thenReturn(true);

        mockMvc.perform(get(path).with(jwt())).andExpect(status().isForbidden());
    }

    @TestConfiguration
    @EnableMethodSecurity
    static class TestSecurityConfig {
        @Bean
        SecurityFilterChain testFilterChain(HttpSecurity http) throws Exception {
            http.csrf(csrf -> csrf.disable())
                    .authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
            return http.build();
        }
    }
}
