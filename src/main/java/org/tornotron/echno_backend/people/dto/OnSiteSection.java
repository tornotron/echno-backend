package org.tornotron.echno_backend.people.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

/** Who is on site, each person once across projects. */
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Who is on site, each person counted once across projects. Today: clocked in inside the "
        + "project geofence (or on a project without one) and not yet clocked out. A past date: clocked in on site.")
public record OnSiteSection(
        @Schema(description = "Whether the caller may see this section.", example = "GRANTED")
        SectionAccess access,
        @Schema(nullable = true, description = "People on site. Null when access is DENIED.", example = "86")
        Integer onSite,
        @Schema(nullable = true, description = "People present: with a morning clock-in on the date.", example = "95")
        Integer present,
        @Schema(nullable = true, description = "Present, but every clock-in was outside the project geofence.", example = "3")
        Integer outsideGeofence) {

    public static OnSiteSection denied() {
        return new OnSiteSection(SectionAccess.DENIED, null, null, null);
    }
}
