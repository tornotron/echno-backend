package org.tornotron.echno_backend.modules.inspections.repositories;

import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.inspections.InspectionCategory;
import org.tornotron.echno_backend.modules.inspections.NcrStatus;
import org.tornotron.echno_backend.modules.inspections.NcrType;
import org.tornotron.echno_backend.modules.inspections.domain.Inspection;
import org.tornotron.echno_backend.modules.inspections.domain.Ncr;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Builds the optional list filters as a JPA {@link Specification}. Only non-null
 * arguments become predicates, which avoids binding null-typed parameters on the
 * Postgres wire protocol. Organization scoping is handled separately by the
 * Hibernate {@code orgFilter} enabled per request.
 */
public final class NcrSpecifications {

    private NcrSpecifications() {}

    /**
     * The reports on the projects a reader reaches, by the project of the inspection each was raised
     * against, as a query condition so paging and totals stay right. Nothing passes when the reach
     * is empty.
     */
    public static Specification<Ncr> reachedBy(ProjectReach reach) {
        return (root, query, cb) -> {
            if (reach.everything()) {
                return cb.conjunction();
            }
            if (reach.projectIds().isEmpty()) {
                return cb.disjunction();
            }
            Subquery<UUID> onProjects = query.subquery(UUID.class);
            Root<Inspection> inspection = onProjects.from(Inspection.class);
            onProjects.select(inspection.get("id")).where(inspection.get("projectId").in(reach.projectIds()));
            return root.get("inspectionId").in(onProjects);
        };
    }

    /**
     * Case-insensitive search over the NCR number and title (#1154). A null or blank term matches
     * everything.
     */
    public static Specification<Ncr> matching(String search) {
        String pattern = InspectionSpecifications.likePattern(search);
        return (root, query, cb) -> pattern == null ? cb.conjunction() : cb.or(
                cb.like(cb.lower(root.get("ncrNumber")), pattern, '\\'),
                cb.like(cb.lower(root.get("title")), pattern, '\\'));
    }

    /**
     * The reports raised against an inspection of this category (#1130). An NCR has no category of
     * its own, so this is answered through its inspection, as the project is. A null category
     * matches everything.
     */
    public static Specification<Ncr> ofInspectionCategory(InspectionCategory category) {
        return (root, query, cb) -> {
            if (category == null) {
                return cb.conjunction();
            }
            Subquery<UUID> ofCategory = query.subquery(UUID.class);
            Root<Inspection> inspection = ofCategory.from(Inspection.class);
            ofCategory.select(inspection.get("id")).where(cb.equal(inspection.get("category"), category));
            return root.get("inspectionId").in(ofCategory);
        };
    }

    /**
     * Raised at or after {@code fromInclusive} and before {@code toExclusive}, either bound
     * optional (#1130). The bounds are instants on the stored clock, which the caller works out
     * from the site dates asked for.
     */
    public static Specification<Ncr> raisedBetween(LocalDateTime fromInclusive, LocalDateTime toExclusive) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (fromInclusive != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), fromInclusive));
            }
            if (toExclusive != null) {
                predicates.add(cb.lessThan(root.get("createdAt"), toExclusive));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    /**
     * Neither verified nor closed: the corrective work is still to be done or accepted (#1130).
     */
    public static Specification<Ncr> awaitingAction() {
        return (root, query, cb) -> cb.not(root.get("status").in(NcrStatus.VERIFIED, NcrStatus.CLOSED));
    }

    /** Awaiting action and with a target date before {@code today} (#1130). */
    public static Specification<Ncr> overdueOn(LocalDate today) {
        return awaitingAction().and((root, query, cb) -> cb.lessThan(root.get("targetDate"), today));
    }

    public static Specification<Ncr> withFilters(UUID inspectionId,
                                                 NcrType type,
                                                 NcrStatus status,
                                                 Long siteEngineerId,
                                                 Long raisedById,
                                                 Long verifiedById,
                                                 Long closedById,
                                                 Boolean open) {
        return withFilters(null, inspectionId, type, status, siteEngineerId, raisedById,
                verifiedById, closedById, open);
    }

    /**
     * As above, narrowed to one project. An NCR carries no project of its own; it belongs to
     * the project of the inspection it was raised against, so the filter is a subquery over the
     * tenant's inspections rather than a column on the report. {@code Inspection} is itself
     * filtered to the tenant, so a project id from another organization matches no inspection
     * and therefore no report.
     */
    public static Specification<Ncr> withFilters(Long projectId,
                                                 UUID inspectionId,
                                                 NcrType type,
                                                 NcrStatus status,
                                                 Long siteEngineerId,
                                                 Long raisedById,
                                                 Long verifiedById,
                                                 Long closedById,
                                                 Boolean open) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (projectId != null) {
                Subquery<UUID> ofProject = query.subquery(UUID.class);
                Root<Inspection> inspection = ofProject.from(Inspection.class);
                ofProject.select(inspection.get("id"))
                        .where(cb.equal(inspection.get("projectId"), projectId));
                predicates.add(root.get("inspectionId").in(ofProject));
            }
            if (inspectionId != null) {
                predicates.add(cb.equal(root.get("inspectionId"), inspectionId));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (siteEngineerId != null) {
                predicates.add(cb.equal(root.get("siteEngineerId"), siteEngineerId));
            }
            // The three people the accountability trail names, each an employee id of
            // this tenant. They narrow within the tenant and never past it: the org
            // scope is a separate condition the filter adds to every query, so an id
            // belonging to somebody in another organization matches no row here rather
            // than reaching their reports.
            if (raisedById != null) {
                predicates.add(cb.equal(root.get("raisedById"), raisedById));
            }
            if (verifiedById != null) {
                predicates.add(cb.equal(root.get("verifiedById"), verifiedById));
            }
            if (closedById != null) {
                predicates.add(cb.equal(root.get("closedById"), closedById));
            }
            if (open != null) {
                // The punch list: everything still outstanding, which is every NCR that
                // has not been closed. Expressed as one flag rather than making a client
                // enumerate six statuses and get it wrong when a seventh is added.
                Predicate notClosed = cb.notEqual(root.get("status"), NcrStatus.CLOSED);
                predicates.add(open ? notClosed : cb.equal(root.get("status"), NcrStatus.CLOSED));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
