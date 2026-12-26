package org.tornotron.echno_backend.issue.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Map;

/**
 * Aggregate issue counts for the issues dashboard, computed server-side over
 * the active filters (project / search / type) so the stats stay accurate when
 * the table is server-paginated.
 *
 * @param total    total matching issues across every status
 * @param byStatus count per status, keyed by the {@code IssueStatus} name
 *                 (e.g. {@code "open"}, {@code "inProgress"}); statuses with no
 *                 matches are omitted, so consumers should default absent keys
 *                 to zero
 */
@Schema(description = "Counts of issues.")
public record IssueStatsDto(@Schema(description = "Total number of issues.") long total, @Schema(description = "Issue count per status.") Map<String, Long> byStatus) {
}
