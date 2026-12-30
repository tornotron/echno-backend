package org.tornotron.echno_backend.finance.report.web;

import org.junit.jupiter.api.Test;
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
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.Series;
import org.tornotron.echno_backend.finance.report.dtos.DocumentsIssuedReport.SeriesRow;
import org.tornotron.echno_backend.finance.report.service.DocumentsIssuedReportService;
import org.tornotron.echno_backend.finance.report.service.ReportService;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;

import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Web-slice test for the GST documents-issued summary: a caller the access matrix lets read finance
 * gets the rows, one it does not is refused before the service runs, and the date range is required.
 */
@WebMvcTest(ReportControllerWeb.class)
@Import(DocumentsIssuedEndpointTest.TestSecurityConfig.class)
class DocumentsIssuedEndpointTest {

    private static final String PATH = "/api/v1/finance/reports/web/documents-issued";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ReportService reportService;

    @MockitoBean
    private DocumentsIssuedReportService documentsIssuedService;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    @Test
    void aCallerWhoMayReadFinanceGetsTheRows() throws Exception {
        LocalDate from = LocalDate.of(2027, 1, 1);
        LocalDate to = LocalDate.of(2027, 1, 31);
        when(access.can("finance", "read")).thenReturn(true);
        when(documentsIssuedService.documentsIssued(from, to)).thenReturn(new DocumentsIssuedReport(from, to,
                List.of(new SeriesRow(Series.INVOICE, "Customer invoices", "SCH/NNNN/YYYY",
                        "SCH/0001/2027", "SCH/0004/2027", 4, 1, 0, 3, 0))));

        mockMvc.perform(get(PATH).param("fromDate", "2027-01-01").param("toDate", "2027-01-31").with(jwt()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[0].series").value("INVOICE"))
                .andExpect(jsonPath("$.rows[0].firstNumber").value("SCH/0001/2027"))
                .andExpect(jsonPath("$.rows[0].cancelledCount").value(1))
                .andExpect(jsonPath("$.rows[0].netIssued").value(3));
    }

    @Test
    void aCallerWhoMayNotReadFinanceIsRefused() throws Exception {
        when(access.can("finance", "read")).thenReturn(false);

        mockMvc.perform(get(PATH).param("fromDate", "2027-01-01").param("toDate", "2027-01-31").with(jwt()))
                .andExpect(status().isForbidden());
        verify(documentsIssuedService, never()).documentsIssued(any(), any());
    }

    @Test
    void theRangeIsRequired() throws Exception {
        when(access.can("finance", "read")).thenReturn(true);

        mockMvc.perform(get(PATH).param("fromDate", "2027-01-01").with(jwt()))
                .andExpect(status().isBadRequest());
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
