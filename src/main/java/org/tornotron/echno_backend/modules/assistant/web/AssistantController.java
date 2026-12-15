package org.tornotron.echno_backend.modules.assistant.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.common.customAnnotation.RequireSubscription;
import org.tornotron.echno_backend.common.pagination.PageQuery20;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.response.SubscriptionErrorResponse;
import org.tornotron.echno_backend.modules.assistant.AssistantModule;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.dto.AskRequest;
import org.tornotron.echno_backend.modules.assistant.dto.AskResponse;
import org.tornotron.echno_backend.modules.assistant.dto.QueryLogDto;
import org.tornotron.echno_backend.modules.assistant.service.AssistantService;

/**
 * The mobile surface of the Assistant: ask a question, and read back your own. Its twin
 * {@link AssistantControllerWeb} under {@code /web} exposes the same two operations under the
 * same guards, and adds the organization's audit listing for the office.
 */
@RestController
@RequestMapping("/api/v1/assistant")
@RequireSubscription(feature = AssistantModule.FEATURE_KEY)
@AssistantModuleEnabled
@RequiredArgsConstructor
@Tag(name = "Assistant", description = "Mobile surface of the Assistant: ask a question about your projects and read your own history.")
public class AssistantController {

    private final AssistantService service;

    @PostMapping("/ask")
    @PreAuthorize(AssistantModule.ASK_GUARD)
    @Operation(summary = "Ask the assistant a question",
            description = "Answers from the organization's own records, as the caller: only what the caller may read "
                    + "reaches the answer. The outcome says whether it is an answer, a question back, a decline "
                    + "that names what was looked for, an answer missing some sources, or unavailable.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "The reply, whatever its outcome"),
            @ApiResponse(responseCode = "400", description = "The question is blank or too long"),
            @ApiResponse(responseCode = "402",
                    description = "Organization does not have an active Assistant entitlement when entitlement enforcement is enabled (advisory mode does not refuse).",
                    content = @Content(schema = @Schema(implementation = SubscriptionErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller does not hold assistant:ask in the current tenant"),
            @ApiResponse(responseCode = "429",
                    description = "Caller exceeded the per-user question rate limit; Retry-After gives seconds to wait.",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    })
    public AskResponse ask(@Valid @RequestBody AskRequest request) {
        return service.ask(request);
    }

    @GetMapping("/queries")
    @PreAuthorize(AssistantModule.ASK_GUARD)
    @Operation(summary = "List your own questions, newest first",
            description = "Returns a page of the questions the caller has asked. Other people's questions are never listed.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "A page of the caller's own audited questions"),
            @ApiResponse(responseCode = "402",
                    description = "Organization does not have an active Assistant entitlement when entitlement enforcement is enabled (advisory mode does not refuse).",
                    content = @Content(schema = @Schema(implementation = SubscriptionErrorResponse.class))),
            @ApiResponse(responseCode = "403", description = "Caller does not hold assistant:ask in the current tenant"),
            @ApiResponse(responseCode = "429",
                    description = "Caller exceeded the per-user question rate limit; Retry-After gives seconds to wait.",
                    content = @Content(schema = @Schema(implementation = ProblemDetail.class)))
    })
    public PageResponse<QueryLogDto> queries(@Valid PageQuery20 page) {
        return PageResponse.of(service.history(page.getPageNo(), page.getPageSize()));
    }
}
