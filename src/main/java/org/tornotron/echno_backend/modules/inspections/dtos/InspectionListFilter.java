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
                                   LocalDate to) {
}
