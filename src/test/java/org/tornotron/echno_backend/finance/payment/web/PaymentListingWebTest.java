package org.tornotron.echno_backend.finance.payment.web;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.tornotron.echno_backend.common.configuration.KeycloakAuthorizationService;
import org.tornotron.echno_backend.common.configuration.RPTCache;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.finance.payment.domain.PaymentStatus;
import org.tornotron.echno_backend.finance.payment.service.PaymentService;
import org.tornotron.echno_backend.modules.access.guard.AccessGuard;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The customer payment list behind its guard: the same {@code finance:read} the get by id takes,
 * the filters bound from the query string and passed through, and the page envelope in the answer.
 * The service is mocked; the query itself is pinned in {@code PaymentServiceIT}.
 */
@WebMvcTest(PaymentControllerWeb.class)
@Import(PaymentListingWebTest.TestSecurityConfig.class)
class PaymentListingWebTest {

    private static final String LIST = "/api/v1/finance/payments/web";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PaymentService service;

    @MockitoBean(name = "access")
    private AccessGuard access;

    @MockitoBean
    private KeycloakAuthorizationService keycloakAuthorizationService;

    @MockitoBean
    private RPTCache rptCache;

    @Test
    void aCallerWhoMayNotReadFinanceIsRefusedAndNothingIsRead() throws Exception {
        when(access.can("finance", "read")).thenReturn(false);

        mockMvc.perform(get(LIST).with(jwt())).andExpect(status().isForbidden());

        verifyNoInteractions(service);
    }

    @Test
    void theListTakesTheSameGuardAsTheGetById() throws Exception {
        UUID id = UUID.randomUUID();
        when(access.can("finance", "read")).thenReturn(false);

        mockMvc.perform(get(LIST + "/{id}", id).with(jwt())).andExpect(status().isForbidden());
        mockMvc.perform(get(LIST).with(jwt())).andExpect(status().isForbidden());
    }

    @Test
    void everyFilterAndThePageBoundsReachTheService() throws Exception {
        UUID invoiceId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        when(access.can("finance", "read")).thenReturn(true);
        when(service.findAll(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenAnswer(invocation -> new PageImpl<>(List.of(), PageRequest.of(1, 10), 15));

        mockMvc.perform(get(LIST).with(jwt())
                        .param("invoiceId", invoiceId.toString())
                        .param("customerId", customerId.toString())
                        .param("status", "REVERSED")
                        .param("from", "2026-08-01")
                        .param("to", "2026-08-31")
                        .param("pageNo", "1")
                        .param("pageSize", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(10))
                .andExpect(jsonPath("$.totalElements").value(15))
                .andExpect(jsonPath("$.totalPages").value(2));

        verify(service).findAll(eq(invoiceId), eq(customerId), eq(PaymentStatus.REVERSED),
                eq(LocalDate.of(2026, 8, 1)), eq(LocalDate.of(2026, 8, 31)), eq(1), eq(10));
    }

    @Test
    void anUnfilteredListAsksForTheFirstDefaultSizedPage() throws Exception {
        when(access.can("finance", "read")).thenReturn(true);
        when(service.findAll(any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenAnswer(invocation -> new PageImpl<>(List.of()));

        mockMvc.perform(get(LIST).with(jwt())).andExpect(status().isOk());

        verify(service).findAll(isNull(), isNull(), isNull(), isNull(), isNull(), eq(0),
                eq(PageQuery.DEFAULT_PAGE_SIZE));
    }

    @Test
    void aStatusOutsidePostedAndReversedIsABadRequest() throws Exception {
        when(access.can("finance", "read")).thenReturn(true);

        mockMvc.perform(get(LIST).with(jwt()).param("status", "PENDING"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(service);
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
