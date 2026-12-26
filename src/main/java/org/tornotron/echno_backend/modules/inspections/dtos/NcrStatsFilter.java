package org.tornotron.echno_backend.modules.inspections.dtos;

import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.NcrType;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The narrowing an NCR stats read counts over (#1130): the register's filters without status and
 * open, which the figures break down by, plus the category of the inspection a report was raised
 * against and a period on the date it was raised. Every field is optional and they narrow together.
 *
 * @param category the category of the inspection each report was raised against
 * @param from     earliest raised date, inclusive, in the sites' zone
 * @param to       latest raised date, inclusive, in the sites' zone
 */
public record NcrStatsFilter(Long projectId,
                             UUID inspectionId,
                             NcrType type,
                             InspectionCategory category,
                             Long siteEngineerId,
                             Long raisedById,
                             Long verifiedById,
                             Long closedById,
                             String search,
                             LocalDate from,
                             LocalDate to) {

    /** No narrowing at all: every report the caller can see. */
    public static NcrStatsFilter none() {
        return new NcrStatsFilter(null, null, null, null, null, null, null, null, null, null, null);
    }

    /** This filter narrowed to another site engineer, in place of the one it names. */
    public NcrStatsFilter withSiteEngineer(Long employeeId) {
        return new NcrStatsFilter(projectId, inspectionId, type, category, employeeId, raisedById,
                verifiedById, closedById, search, from, to);
    }

    /** This filter over another raised-date period. */
    public NcrStatsFilter withPeriod(LocalDate periodFrom, LocalDate periodTo) {
        return new NcrStatsFilter(projectId, inspectionId, type, category, siteEngineerId, raisedById,
                verifiedById, closedById, search, periodFrom, periodTo);
    }
}
