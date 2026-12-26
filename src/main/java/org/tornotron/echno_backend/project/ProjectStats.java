package org.tornotron.echno_backend.project;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.common.stats.SpecificationAggregates;
import org.tornotron.echno_backend.project.dto.ProjectStatsDto;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;
import org.tornotron.echno_backend.task.Task;

import java.util.List;
import java.util.Map;

/**
 * Counts the figures of {@link ProjectStatsDto} over a project specification, in three grouped
 * reads and without loading a project (#1130). The specification is the listing's own (search and
 * access filter), so the figures cover exactly the projects the listing pages through.
 */
final class ProjectStats {

    private ProjectStats() {}

    static ProjectStatsDto of(EntityManager entityManager, Specification<Project> spec) {
        Map<ProjectCreationStatus, Long> byStatus = SpecificationAggregates.tally(ProjectCreationStatus.class);
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Project.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Project> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Project> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root));
                    }
                })) {
            SpecificationAggregates.add(byStatus, (ProjectCreationStatus) row.get(0),
                    SpecificationAggregates.asLong(row.get(1)));
        }

        Tuple overall = SpecificationAggregates.groupBy(entityManager, Project.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Project> root, CriteriaBuilder cb) {
                        return List.of();
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Project> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        Expression<String> city = cb.nullif(cb.lower(cb.trim(root.<String>get("projectCity"))), "");
                        return List.of(cb.count(root), cb.countDistinct(city), cb.sum(progressOf(root, query, cb)));
                    }
                }).get(0);
        long total = SpecificationAggregates.asLong(overall.get(0));

        Tuple team = SpecificationAggregates.groupBy(entityManager, Project.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Project> root, CriteriaBuilder cb) {
                        return List.of();
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Project> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.countDistinct(root.join("employees").get("id")));
                    }
                }).get(0);

        return new ProjectStatsDto(total,
                SpecificationAggregates.breakdown(ProjectCreationStatus.class, byStatus, Enum::name),
                byStatus.getOrDefault(ProjectCreationStatus.open, 0L)
                        + byStatus.getOrDefault(ProjectCreationStatus.approved, 0L),
                byStatus.getOrDefault(ProjectCreationStatus.completed, 0L)
                        + byStatus.getOrDefault(ProjectCreationStatus.closed, 0L),
                SpecificationAggregates.asLong(overall.get(1)),
                SpecificationAggregates.asLong(team.get(0)),
                SpecificationAggregates.mean(SpecificationAggregates.asDouble(overall.get(2)), total));
    }

    /**
     * One project's progress in SQL, as the summary listing reports it: the mean of its tasks'
     * progress, ignoring tasks with none, and 0 for a project with nothing to average.
     */
    private static Expression<Double> progressOf(Root<Project> root, AbstractQuery<?> query, CriteriaBuilder cb) {
        Subquery<Double> mean = query.subquery(Double.class);
        Root<Task> task = mean.from(Task.class);
        mean.select(cb.avg(task.<Double>get("progress")))
                .where(cb.equal(task.get("project").get("id"), root.get("id")));
        return cb.coalesce(mean, 0.0);
    }
}
