package org.tornotron.echno_backend.common.service;

import org.tornotron.echno_backend.common.entity.AttachmentDto;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.AccessService;
import org.tornotron.echno_backend.modules.access.api.AccessSubject;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.task.dto.TaskDto;
import org.tornotron.echno_backend.wbs.dto.WbsElementDto;

/**
 * What a caller may see of the people, files and issues that ride along on a task, a project, a WBS
 * element or an organization. Every service that returns one of those to a caller asks here first, so
 * the rule lives in one place ({@code ReaderViewRatchetTest} holds the endpoints to it).
 *
 * <p>Each part is decided by the permission that governs that data everywhere else, from the caller's
 * own grants and never from anything in the request:
 * <ul>
 *   <li><b>People</b>: the full employee record (contact details, date of birth, emergency contact,
 *       CV, files) only for a caller who reads the staff directory, {@code team:read} across the
 *       organization. Anyone else gets a summary: id, name, designation, photo, and the organization
 *       id the record is parsed by.</li>
 *   <li><b>Files</b>: every file for a caller who reads documents across the organization, otherwise
 *       only the files shared with the client on a project the caller reaches, as
 *       {@link ClientDocuments} decides for the attachment list (#1144).</li>
 *   <li><b>Issues</b>: a task's issues and their comments only where the caller reads issues on the
 *       task's project; an empty list otherwise.</li>
 * </ul>
 * A client or owner, who holds none of those reads, gets the summary, the shared files and no issues.
 * Every member of staff holds all three through the employee baseline and sees what they always saw.
 * A caller who cannot be resolved sees the least.
 */
@Component
public class ReaderView {

    static final String TEAM = "team";
    static final String ISSUES = "issues";

    private final AccessService access;
    private final CurrentEmployeeService currentEmployee;
    private final EmployeeRepository employees;

    public ReaderView(AccessService access, CurrentEmployeeService currentEmployee, EmployeeRepository employees) {
        this.access = access;
        this.currentEmployee = currentEmployee;
        this.employees = employees;
    }

    /** What the caller may see in the organization the request is scoped to. Read once per response. */
    public Reader reader() {
        Long organizationId = TenantContext.getCurrentOrgId();
        if (organizationId == null) {
            return Reader.LEAST;
        }
        return currentEmployee.currentEmployee()
                .map(employee -> readerFor(new AccessSubject(organizationId, employee.getId(),
                        employee.getUser() == null ? null : employee.getUser().getId())))
                .orElse(Reader.LEAST);
    }

    /**
     * Whether the caller, the user {@code userId}, reads the staff directory of {@code organization}:
     * the test for receiving its roster and project tree in an organization list. Decided in that
     * organization, from the caller's own membership there, looked up by one indexed read whichever
     * organization the request is scoped to; a caller who is not an employee there does not.
     */
    public boolean readsDirectoryOf(Organization organization, Long userId) {
        if (organization == null || organization.getId() == null || userId == null) {
            return false;
        }
        return employees.findEmployeeIdOfUserIn(userId, organization.getId())
                .map(employeeId -> access.filter(new AccessSubject(organization.getId(), employeeId, userId),
                        new AccessPermission(TEAM, AccessPermission.READ)).everything())
                .orElse(false);
    }

    private Reader readerFor(AccessSubject subject) {
        return new Reader(
                access.filter(subject, new AccessPermission(TEAM, AccessPermission.READ)).everything(),
                ProjectReach.of(access.filter(subject, new AccessPermission(DocumentsAccess.AREA, AccessPermission.READ))),
                ProjectReach.of(access.filter(subject, new AccessPermission(ISSUES, AccessPermission.READ))));
    }

    /**
     * One caller's view.
     *
     * @param directory whether the caller reads the staff directory across the organization
     * @param documents the projects whose files the caller reads in full
     * @param issues    the projects whose issues the caller reads
     */
    public record Reader(boolean directory, ProjectReach documents, ProjectReach issues) {

        /** Sees everything: staff through the employee baseline. */
        public static final Reader EVERYTHING = new Reader(true, ProjectReach.all(), ProjectReach.all());

        /** Sees the least: a summary of each person, the shared files of no project, and no issues. */
        public static final Reader LEAST = new Reader(false, ProjectReach.none(), ProjectReach.none());

        public Reader {
            Objects.requireNonNull(documents, "documents");
            Objects.requireNonNull(issues, "issues");
        }

        /** Whether this view leaves every record as it is. */
        public boolean seesEverything() {
            return directory && documents.everything() && issues.everything();
        }

        /** An employee as this caller may see them. */
        public EmployeeDto person(EmployeeDto employee) {
            if (employee == null || directory) {
                return employee;
            }
            return summary(employee);
        }

        public List<EmployeeDto> people(List<EmployeeDto> employees) {
            if (employees == null || directory) {
                return employees;
            }
            return employees.stream().map(Reader::summary).toList();
        }

        /** A task as this caller may see it: its people, its files and its issues. */
        public TaskDto task(TaskDto task) {
            if (task == null || seesEverything()) {
                return task;
            }
            return task.toBuilder()
                    .creator(person(task.creator()))
                    .assignees(peopleSet(task.assignees()))
                    .attachments(ClientDocuments.visible(task.attachments(), task.projectId(), documents))
                    .issues(task.issues() == null || issues.admits(task.projectId()) ? task.issues() : List.of())
                    .build();
        }

        /**
         * A record's files as this caller may see them: all of them for a caller who reads documents
         * across the organization, otherwise only the ones shared with the client, and only on a
         * project the caller reaches. The rule {@link ClientDocuments} applies to the documents list.
         */
        public List<AttachmentDto> files(List<AttachmentDto> files, Long projectId) {
            return ClientDocuments.visible(files, projectId, documents);
        }

        public List<TaskDto> tasks(List<TaskDto> tasks) {
            if (tasks == null || seesEverything()) {
                return tasks;
            }
            return tasks.stream().map(this::task).toList();
        }

        /** A project as this caller may see it: its team, its files and its tasks. */
        public ProjectDto project(ProjectDto project) {
            if (project == null || seesEverything()) {
                return project;
            }
            return project.toBuilder()
                    .employees(people(project.employees()))
                    .attachments(ClientDocuments.visible(project.attachments(), project.id(), documents))
                    .tasks(tasks(project.tasks()))
                    .build();
        }

        /** A WBS element, and its children, as this caller may see them: who created each. */
        public WbsElementDto wbs(WbsElementDto element) {
            if (element == null || directory) {
                return element;
            }
            return element.toBuilder()
                    .createdBy(person(element.createdBy()))
                    .children(element.children() == null ? null : element.children().stream().map(this::wbs).toList())
                    .build();
        }

        private Set<EmployeeDto> peopleSet(Set<EmployeeDto> employees) {
            if (employees == null || directory) {
                return employees;
            }
            return employees.stream().map(Reader::summary).collect(Collectors.toCollection(LinkedHashSet::new));
        }

        /**
         * The employee summary: who the person is and what they do, nothing about how to reach them or
         * about their life. The organization id stays because the record is parsed by it. The user id
         * is left out: it is never serialized, and nothing that reads a summary needs it.
         */
        static EmployeeDto summary(EmployeeDto employee) {
            return EmployeeDto.builder()
                    .id(employee.id())
                    .organizationId(employee.organizationId())
                    .employeeName(employee.employeeName())
                    .designation(employee.designation())
                    .profilePictureUrl(employee.profilePictureUrl())
                    .build();
        }
    }
}
