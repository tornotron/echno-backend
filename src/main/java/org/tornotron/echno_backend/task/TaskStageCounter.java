package org.tornotron.echno_backend.task;

import java.util.Map;
import org.springframework.data.jpa.domain.Specification;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.task.enums.TaskStatus;

/**
 * Splits the tasks a caller may read into the three figures the report shows, by the rule
 * {@link TaskRepository#countByStage()} states. A caller who reads every task of the organization
 * gets that one aggregate; one limited to some projects or links gets the same split over only the
 * tasks the access filter admits, the ones the report lists; one who reads none gets zeros.
 */
record TaskStageCounter(TaskRepository tasks) {

    /** Completed by status, or by progress reaching 100. */
    private static final Specification<Task> COMPLETED = (task, query, cb) -> cb.or(
            cb.equal(task.get("status"), TaskStatus.completed),
            cb.greaterThanOrEqualTo(task.<Double>get("progress"), 100.0));

    /** Not completed, and being worked on or with some progress recorded. */
    private static final Specification<Task> IN_PROGRESS = (task, query, cb) -> cb.and(
            cb.notEqual(task.get("status"), TaskStatus.completed),
            cb.or(cb.isNull(task.<Double>get("progress")), cb.lessThan(task.<Double>get("progress"), 100.0)),
            cb.or(cb.equal(task.get("status"), TaskStatus.onGoing), cb.greaterThan(task.<Double>get("progress"), 0.0)));

    Map<String, Long> count(AccessFilter visible) {
        if (visible.isEmpty()) {
            return split(0, 0, 0);
        }
        if (visible.everything()) {
            TaskRepository.TaskStageCounts counts = tasks.countByStage();
            return split(counts.getTotal(), counts.getCompleted(), counts.getInProgress());
        }
        return count(TaskAccess.admittedBy(visible));
    }

    /** The same split over the tasks {@code among} admits. */
    Map<String, Long> count(Specification<Task> among) {
        return split(tasks.count(among), tasks.count(among.and(COMPLETED)), tasks.count(among.and(IN_PROGRESS)));
    }

    private static Map<String, Long> split(long total, long completed, long inProgress) {
        return Map.of(
                "COMPLETED", completed,
                "IN_PROGRESS", inProgress,
                "NOT_STARTED", total - completed - inProgress);
    }
}
