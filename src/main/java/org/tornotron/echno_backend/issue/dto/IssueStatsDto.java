package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;

/**
 * Issue counts for dashboards, computed in the database over the active filters, so they stay
 * accurate however the table is paged (#1130).
 *
 * <p>"Open" is the backend's definition so no client has to restate it: every status except
 * resolved and closed.
 *
 * @param total    total matching issues across every status
 * @param byStatus count per status, keyed by the {@code IssueStatus} name; every status is present,
 *                 zero when none match
 * @param open     issues neither resolved nor closed
 * @param blocked  issues in the blocked status
 */
@Schema(description = "Counts of issues.")
public record IssueStatsDto(
        @Schema(description = "Total number of issues.") long total,
        @Schema(description = "Issue count per status, keyed by the status name. Every status is present, zero when "
                + "none match.") Map<String, Long> byStatus,
        @Schema(description = "Issues neither resolved nor closed.") long open,
        @Schema(description = "Issues in the blocked status.") long blocked) {
}
