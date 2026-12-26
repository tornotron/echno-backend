package org.tornotron.echno_backend.project;

import java.time.ZoneOffset;
import java.time.ZoneId;
import org.tornotron.echno_backend.project.dto.ProjectActivityDto;
import org.tornotron.echno_backend.task.enums.TaskStatus;
import org.tornotron.echno_backend.employee.Employee;
import jakarta.persistence.criteria.Join;
import java.util.TreeSet;
import java.util.SortedSet;
import java.util.Comparator;
import java.util.ArrayList;
import java.time.YearMonth;
import java.time.LocalDateTime;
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
        return of(entityManager, spec, LocalDateTime.now());
    }

    static ProjectStatsDto of(EntityManager entityManager, Specification<Project> spec, LocalDateTime now) {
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
                        return List.of(cb.count(root), cb.countDistinct(city), cb.sum(progressOf(root, query, cb)),
                                cb.count(root.get("endDate")),
                                cb.sum(cb.<Integer>selectCase()
                                        .when(cb.greaterThan(root.<LocalDateTime>get("endDate"), now), 1)
                                        .otherwise(0)));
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
                        Join<Project, Employee> member = root.join("employees");
                        return List.of(cb.countDistinct(member.get("id")), cb.countDistinct(root.get("id")));
                    }
                }).get(0);

        // One row per project that has tasks, so each project weighs the same however many it has.
        List<Tuple> perProject = SpecificationAggregates.groupBy(entityManager, Project.class, spec,
                new SpecificationAggregates.Shape<>() {
                    private Join<Project, Task> task;

                    @Override
                    public List<Expression<?>> groups(Root<Project> root, CriteriaBuilder cb) {
                        task = root.join("tasks");
                        return List.of(root.get("id"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Project> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(task), cb.sum(cb.<Integer>selectCase()
                                // ProjectCompletion's rule: the status, or all of the progress.
                                .when(cb.or(cb.equal(task.get("status"), TaskStatus.completed),
                                        cb.greaterThanOrEqualTo(task.<Double>get("progress"), 100.0)), 1)
                                .otherwise(0)));
                    }
                });
        double completion = 0;
        for (Tuple row : perProject) {
            completion += SpecificationAggregates.asDouble(row.get(2)) * 100 / SpecificationAggregates.asLong(row.get(1));
        }

        return new ProjectStatsDto(total,
                SpecificationAggregates.breakdown(ProjectCreationStatus.class, byStatus, Enum::name),
                byStatus.getOrDefault(ProjectCreationStatus.open, 0L)
                        + byStatus.getOrDefault(ProjectCreationStatus.approved, 0L),
                byStatus.getOrDefault(ProjectCreationStatus.completed, 0L)
                        + byStatus.getOrDefault(ProjectCreationStatus.closed, 0L),
                SpecificationAggregates.asLong(overall.get(1)),
                SpecificationAggregates.asLong(team.get(0)),
                SpecificationAggregates.mean(SpecificationAggregates.asDouble(overall.get(2)), total),
                SpecificationAggregates.asLong(team.get(1)),
                SpecificationAggregates.asLong(overall.get(3)),
                SpecificationAggregates.asLong(overall.get(4)),
                SpecificationAggregates.mean(completion, perProject.size()));
    }

    /**
     * Projects started and completed over one year by month, or over one month by week, with the years
     * that have anything to show. A project starts on its start date, or the day it was created when it
     * has none, and is completed when its status is completed and its end date falls in the bucket.
     *
     * @param zone  the sites' zone; a creation time is stored in UTC and is read there
     * @param month 1 to 12 for weekly buckets of that month; null for the twelve months of the year
     */
    static ProjectActivityDto activity(EntityManager entityManager, Specification<Project> spec,
                                       int year, Integer month, int currentYear, ZoneId zone) {
        int size = month == null ? 12 : (YearMonth.of(year, month).lengthOfMonth() + 6) / 7;
        long[] started = new long[size];
        long[] completed = new long[size];
        SortedSet<Integer> years = new TreeSet<>(Comparator.reverseOrder());
        years.add(currentYear);
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Project.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Project> root, CriteriaBuilder cb) {
                        return List.of(root.get("startDate"), root.get("createdAt"), root.get("endDate"),
                                root.get("status"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Project> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        return List.of(cb.count(root));
                    }
                })) {
            // A start date is site wall-clock time already; a creation time is UTC.
            LocalDateTime start = row.get(0) != null
                    ? (LocalDateTime) row.get(0) : atSite((LocalDateTime) row.get(1), zone);
            LocalDateTime end = (LocalDateTime) row.get(2);
            long count = SpecificationAggregates.asLong(row.get(4));
            if (start != null) {
                years.add(start.getYear());
                tally(started, start, year, month, count);
            }
            if (end != null && row.get(3) == ProjectCreationStatus.completed) {
                tally(completed, end, year, month, count);
            }
        }
        List<ProjectActivityDto.Bucket> buckets = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            buckets.add(new ProjectActivityDto.Bucket(i + 1, started[i], completed[i]));
        }
        return new ProjectActivityDto(year, month, buckets, List.copyOf(years));
    }

    private static LocalDateTime atSite(LocalDateTime utc, ZoneId zone) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime();
    }

    /** Adds the count to the bucket the date falls in: its month, or its week of the month asked for. */
    private static void tally(long[] buckets, LocalDateTime date, int year, Integer month, long count) {
        if (date.getYear() != year || (month != null && date.getMonthValue() != month)) {
            return;
        }
        buckets[month == null ? date.getMonthValue() - 1 : (date.getDayOfMonth() - 1) / 7] += count;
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
