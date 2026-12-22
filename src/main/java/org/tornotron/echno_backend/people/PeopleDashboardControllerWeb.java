package org.tornotron.echno_backend.people;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.tornotron.echno_backend.people.dto.PeopleDashboardDto;
import org.tornotron.echno_backend.people.service.PeopleDashboardService;

import java.time.LocalDate;

/**
 * The People dashboard on the web path. {@link PeopleDashboardController} serves the same handler
 * on the mobile path.
 *
 * <p>Any member may call it, so the guard checks membership only; which sections the caller sees,
 * and over which projects, is settled in {@link PeopleDashboardService} from the
 * {@code people-dashboard:read} grant.
 */
@RestController
@Validated
@RequestMapping("/api/v1/people/web")
@Tag(
        name = "People Dashboard (Web)",
        description = "Headcount, on site, attendance and pending leave approvals for one date. Any member may "
                + "call it; a section the caller's role may not see reads {\"access\":\"DENIED\"}."
)
public class PeopleDashboardControllerWeb {

    private final PeopleDashboardService dashboardService;

    public PeopleDashboardControllerWeb(PeopleDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping("/dashboard")
    @PreAuthorize("@access.isMember()")
    @Operation(
            summary = "Get the People dashboard",
            description = "Figures for one date, today when none is given. With people-dashboard:read across the "
                    + "organization every section covers everyone; held for assigned projects (project manager) "
                    + "headcount is DENIED and on site and attendance cover those projects; without it only the "
                    + "caller's pending leave approvals show. Present means a morning clock-in on the date, each "
                    + "person once across projects."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Dashboard returned"),
            @ApiResponse(responseCode = "400", description = "The date is malformed or in the future"),
            @ApiResponse(responseCode = "403", description = "Caller is not a member of this organization")
    })
    public ResponseEntity<PeopleDashboardDto> getDashboard(
            @Parameter(description = "The date, ISO format. Defaults to today in the attendance time zone.")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(dashboardService.dashboard(date));
    }
}
