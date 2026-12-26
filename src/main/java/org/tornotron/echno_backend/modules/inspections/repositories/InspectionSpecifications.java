package org.tornotron.echno_backend.modules.inspections.repositories;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.InspectionResult;
import org.tornotron.echno_backend.modules.inspections.InspectionStatus;
import java.util.UUID;
import org.tornotron.echno_backend.modules.inspections.InspectionType;
import org.tornotron.echno_backend.modules.inspections.domain.Inspection;
import org.tornotron.echno_backend.project.spatial.SpatialNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Builds the optional list filters as a JPA {@link Specification}. Only non-null
 * arguments become predicates, which avoids binding null-typed parameters on the
 * Postgres wire protocol. Organization scoping is handled separately by the
 * Hibernate {@code orgFilter} enabled per request.
 */
public final class InspectionSpecifications {

    /** Sentinel prefix for a node the caller cannot see: matches nothing. */
    public static final String NO_MATCH = "\u0000";

    private InspectionSpecifications() {}

    /**
     * The inspections on the projects a reader reaches, as a query condition so paging and totals
     * stay right. Nothing passes when the reach is empty.
     */
    public static Specification<Inspection> reachedBy(ProjectReach reach) {
        return (root, query, cb) -> {
            if (reach.everything()) {
                return cb.conjunction();
            }
            return reach.projectIds().isEmpty() ? cb.disjunction() : root.get("projectId").in(reach.projectIds());
        };
    }

    /** Only the inspections this employee is the inspector of; a null id matches everything. */
    public static Specification<Inspection> inspectedBy(Long inspectorId) {
        return (root, query, cb) -> inspectorId == null
                ? cb.conjunction()
                : cb.equal(root.get("inspectorId"), inspectorId);
    }

    /**
     * Case-insensitive search over the inspection number, title and location (#1154). A null or
     * blank term matches everything.
     */
    public static Specification<Inspection> matching(String search) {
        String pattern = likePattern(search);
        return (root, query, cb) -> pattern == null ? cb.conjunction() : cb.or(
                cb.like(cb.lower(root.get("inspectionNumber")), pattern, '\\'),
                cb.like(cb.lower(root.get("title")), pattern, '\\'),
                cb.like(cb.lower(root.get("location")), pattern, '\\'));
    }

    /**
     * Scheduled on or after {@code from} and on or before {@code to}, either bound optional
     * (#1154). An inspection with no scheduled date matches only when both bounds are absent.
     */
    public static Specification<Inspection> scheduledBetween(LocalDate from, LocalDate to) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("scheduledDate"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("scheduledDate"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * Open work (scheduled or in progress) whose scheduled date is before {@code today}: the
     * inspections that should have been carried out by now (#1130).
     */
    public static Specification<Inspection> overdueOn(LocalDate today) {
        return (root, query, cb) -> cb.and(
                root.get("status").in(InspectionStatus.SCHEDULED, InspectionStatus.IN_PROGRESS),
                cb.lessThan(root.get("scheduledDate"), today));
    }

    /**
     * The LIKE pattern for a free-text search: trimmed, lower-cased, with the wildcard
     * characters escaped (escape character backslash) so a user typing "50%" finds "50%".
     *
     * @return the pattern, or null when the term is absent or blank
     */
    public static String likePattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        String escaped = search.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    public static Specification<Inspection> withFilters(Long projectId,
                                                        InspectionStatus status,
                                                        InspectionType type,
                                                        InspectionCategory category,
                                                        String trade,
                                                        UUID tradeId,
                                                        InspectionResult result) {
        return withFilters(projectId, status, type, category, trade, tradeId, result, null);
    }

    /**
     * As above, plus the subtree filter: with a path prefix, only inspections whose node's
     * path starts with it, which is the node itself and everything under it. The prefix comes
     * from an org-scoped lookup of the requested node; a node the caller cannot see yields
     * no prefix and the caller passes {@link #NO_MATCH} to get an empty page.
     */
    public static Specification<Inspection> withFilters(Long projectId,
                                                        InspectionStatus status,
                                                        InspectionType type,
                                                        InspectionCategory category,
                                                        String trade,
                                                        UUID tradeId,
                                                        InspectionResult result,
                                                        String spatialPathPrefix) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (NO_MATCH.equals(spatialPathPrefix)) {
                predicates.add(cb.disjunction());
            } else if (spatialPathPrefix != null) {
                Subquery<UUID> subtree = query.subquery(UUID.class);
                Root<SpatialNode> node = subtree.from(SpatialNode.class);
                subtree.select(node.get("id"))
                        .where(cb.like(node.get("path"), spatialPathPrefix + "%"));
                predicates.add(root.get("spatialNodeId").in(subtree));
            }
            if (projectId != null) {
                predicates.add(cb.equal(root.get("projectId"), projectId));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (category != null) {
                predicates.add(cb.equal(root.get("category"), category));
            }
            if (trade != null) {
                predicates.add(cb.equal(root.get("tradeRef").get("code"), trade.trim().toLowerCase()));
            }
            if (tradeId != null) {
                predicates.add(cb.equal(root.get("tradeRef").get("id"), tradeId));
            }
            if (result != null) {
                predicates.add(cb.equal(root.get("result"), result));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
