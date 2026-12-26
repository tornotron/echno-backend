package org.tornotron.echno_backend.task;

import java.util.Map;

/** Splits the {@link TaskRepository#countByStage()} totals into the three figures the report shows. */
record TaskStageCounter(TaskRepository tasks) {

    Map<String, Long> count() {
        TaskRepository.TaskStageCounts counts = tasks.countByStage();
        return Map.of(
                "COMPLETED", counts.getCompleted(),
                "IN_PROGRESS", counts.getInProgress(),
                "NOT_STARTED", counts.getTotal() - counts.getCompleted() - counts.getInProgress());
    }
}
