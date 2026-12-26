package org.tornotron.echno_backend.modules.inspections.dtos;

import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.InspectionResult;
import org.tornotron.echno_backend.modules.inspections.InspectionStatus;
import org.tornotron.echno_backend.modules.inspections.InspectionType;

import java.time.LocalDate;
import java.util.UUID;

/**
 * The narrowing of an inspection list. Every field is optional and they narrow together.
 *
 * @param spatialNodeId matches inspections on that node and every node under it
 * @param search        case-insensitive match on the inspection number, title or location
 * @param from          earliest scheduled date, inclusive
 * @param to            latest scheduled date, inclusive
 * @param inspectorId   employee id of the inspector
 */
public record InspectionListFilter(Long projectId,
                                   InspectionStatus status,
                                   InspectionType type,
                                   InspectionCategory category,
                                   String trade,
                                   UUID tradeId,
                                   InspectionResult result,
                                   UUID spatialNodeId,
                                   String search,
                                   LocalDate from,
                                   LocalDate to,
                                   Long inspectorId) {

    /** A filter that does not narrow by inspector. */
    public InspectionListFilter(Long projectId, InspectionStatus status, InspectionType type,
                                InspectionCategory category, String trade, UUID tradeId, InspectionResult result,
                                UUID spatialNodeId, String search, LocalDate from, LocalDate to) {
        this(projectId, status, type, category, trade, tradeId, result, spatialNodeId, search, from, to, null);
    }

    /**
     * The narrowing a stats read counts over (#1130): this filter without its status and result,
     * which the stats break down by rather than narrow on.
     */
    public InspectionListFilter forStats() {
        return new InspectionListFilter(projectId, null, type, category, trade, tradeId, null, spatialNodeId,
                search, from, to, inspectorId);
    }

    /** This filter narrowed to another inspector, in place of the one it names. */
    public InspectionListFilter withInspector(Long employeeId) {
        return new InspectionListFilter(projectId, status, type, category, trade, tradeId, result, spatialNodeId,
                search, from, to, employeeId);
    }

    /** This filter over another scheduled-date period. */
    public InspectionListFilter withPeriod(LocalDate periodFrom, LocalDate periodTo) {
        return new InspectionListFilter(projectId, status, type, category, trade, tradeId, result, spatialNodeId,
                search, periodFrom, periodTo, inspectorId);
    }
}
