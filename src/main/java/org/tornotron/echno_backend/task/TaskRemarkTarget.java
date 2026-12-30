package org.tornotron.echno_backend.task;

import java.util.Comparator;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.spi.ClientRemarkTarget;
import org.tornotron.echno_backend.clientremark.spi.RemarkedItem;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessRoleHolders;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;

/**
 * Tasks as items a client may leave a remark on. A remark goes to the task's assignee (the lowest
 * employee id when there are several), else to a project manager on the task's project. The caller
 * reads and changes the task through {@link TaskAccess}, on the task's own facts.
 */
@Component
public class TaskRemarkTarget implements ClientRemarkTarget {

    private final TaskRepository tasks;
    private final TaskAccess taskAccess;
    private final AccessRoleHolders roleHolders;

    public TaskRemarkTarget(TaskRepository tasks, TaskAccess taskAccess, AccessRoleHolders roleHolders) {
        this.tasks = tasks;
        this.taskAccess = taskAccess;
        this.roleHolders = roleHolders;
    }

    @Override
    public ClientRemarkItemType type() {
        return ClientRemarkItemType.TASK;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<RemarkedItem> describe(String itemId) {
        Long id = parse(itemId);
        Long organizationId = TenantContext.getCurrentOrgId();
        if (id == null || organizationId == null) {
            return Optional.empty();
        }
        return tasks.findByIdAndOrganization_Id(id, organizationId).map(task -> {
            RecordFacts facts = TaskAccess.facts(task);
            Long projectId = task.getProject() == null ? null : task.getProject().getId();
            return new RemarkedItem(ClientRemarkItemType.TASK, task.getId().toString(), projectId, task.getTitle(),
                    responsible(task, organizationId, projectId),
                    taskAccess.allows(AccessPermission.READ, facts),
                    taskAccess.allows(AccessPermission.EDIT, facts),
                    projectId == null ? null
                            : "/users/dashboard/projects/all-projects/" + projectId + "/tasks/" + task.getId());
        });
    }

    private Long responsible(Task task, Long organizationId, Long projectId) {
        if (task.getAssignees() != null) {
            Optional<Long> assignee = task.getAssignees().stream()
                    .map(Employee::getId)
                    .min(Comparator.naturalOrder());
            if (assignee.isPresent()) {
                return assignee.get();
            }
        }
        if (projectId == null) {
            return null;
        }
        return roleHolders.onProject(organizationId, projectId, AccessRoleHolders.PROJECT_MANAGER).stream()
                .min(Comparator.naturalOrder())
                .orElse(null);
    }

    private static Long parse(String itemId) {
        try {
            return itemId == null ? null : Long.valueOf(itemId.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
