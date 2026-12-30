package org.tornotron.echno_backend.task;

import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.springframework.beans.factory.annotation.Autowired;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.LocalDate;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Subquery;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.AbstractQuery;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import org.tornotron.echno_backend.common.stats.SpecificationAggregates;
import org.tornotron.echno_backend.task.dto.TaskStatsDto;
import jakarta.persistence.criteria.Predicate;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.tornotron.echno_backend.category.Category;
import org.tornotron.echno_backend.common.payload.PartialUpdateKeys;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.task.mapper.TaskMapper;
import org.tornotron.echno_backend.category.CategoryRepository;
import org.tornotron.echno_backend.common.conversions.DateConversion;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.exception.DatabaseOperationException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.pagination.UnpagedResultCap;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.CurrentEmployeeService;
import org.tornotron.echno_backend.common.service.ReaderView;
import org.tornotron.echno_backend.modules.access.api.AccessFilter;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.RecordFacts;
import org.tornotron.echno_backend.project.ProjectProgressCalculator;
import org.tornotron.echno_backend.employee.Employee;
import org.tornotron.echno_backend.employee.EmployeeRepository;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.project.Project;
import org.tornotron.echno_backend.project.ProjectCompletion;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.task.dto.TaskCreationDto;
import org.tornotron.echno_backend.task.dto.TaskDto;
import org.tornotron.echno_backend.task.dto.TaskPatchDto;
import org.tornotron.echno_backend.task.dto.TaskSimpleDto;
import org.tornotron.echno_backend.task.enums.TaskStatus;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Service class for managing tasks.
 * Handles business logic related to task creation, retrieval, updates, and deletion.
 *
 * <p>Every read is narrowed to the tasks the caller may read on the access matrix
 * ({@link TaskAccess}): the lists in the query, and a single task by reporting one the caller may
 * not read as missing. A new task is checked on where it will be recorded, and an edit on the task
 * as it stands and as the edit leaves it.
 */
@Service
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);

    private static final String TASKS_FOLDER = "tasks";

    /**
     * Keys the web client puts in a task update that this endpoint has no field for, and drops on
     * purpose rather than noisily. See {@link PartialUpdateKeys} for why the rest are warned about
     * rather than refused.
     *
     * <p>{@code attachments} is the only one: the client sets {@code attachments: []} on every
     * update so the backend can tell "no upload" from "untouched", and the files themselves travel
     * as their own multipart part, so the key in the JSON part carries nothing to apply.
     *
     * <p>{@code creatorId}, {@code priority} and {@code projectId} are deliberately not here.
     * They arrive only when a caller sets them, and each is on the list in echno-core#57 as
     * something the client should stop sending: {@code creatorId} carries the editing user, so
     * honouring it would rewrite a task's creator to whoever last touched it; {@code priority} has
     * no column anywhere; and there is no "move task" screen behind {@code projectId}. A warning
     * for each is the point.
     */
    private static final Set<String> DELIBERATELY_DROPPED_UPDATE_KEYS = Set.of("attachments");

    private final TaskRepository taskRepository;
    private final EmployeeRepository employeeRepository;
    private final ProjectRepository projectRepository;
    private final CategoryRepository categoryRepository;
    private final AttachmentService attachmentService;
    private final CurrentEmployeeService currentEmployeeService;
    private final TaskMapper taskMapper;
    private final PayloadValidator payloadValidator;
    private final ProjectCompletion projectCompletion;
    private final TaskAccess taskAccess;
    private final ClientRemarkGate clientRemarkGate;
    private final ReaderView readerView;

    @PersistenceContext
    private EntityManager entityManager;

    private Clock siteClock = SiteClockConfiguration.defaultClock();

    @Autowired
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    /**
     * Constructs a TaskService with the necessary repositories.
     *
     * @param taskRepository     The repository for task data access.
     * @param employeeRepository The repository for employee data access.
     * @param projectRepository  The repository for project data access.
     * @param categoryRepository The repository for category data access.
     * @param attachmentService  The service for attachment operations.
     * @param currentEmployeeService Resolves the caller to the employee a task is recorded as
     *                           having been created by.
     * @param taskMapper         The mapper between tasks and their DTOs.
     * @param payloadValidator   Runs the create payload's own constraints.
     * @param projectCompletion  Completes or reopens the project when its tasks change.
     * @param taskAccess         Which tasks the caller may read and change.
     * @param clientRemarkGate   Holds a task against changes while it has an open client remark.
     * @param readerView         What the caller may see of a task's people, files and issues.
     */
    public TaskService(TaskRepository taskRepository,
                       EmployeeRepository employeeRepository,
                       ProjectRepository projectRepository,
                       CategoryRepository categoryRepository,
                       AttachmentService attachmentService,
                       CurrentEmployeeService currentEmployeeService,
                       TaskMapper taskMapper,
                       PayloadValidator payloadValidator,
                       ProjectCompletion projectCompletion,
                       TaskAccess taskAccess,
                       ClientRemarkGate clientRemarkGate,
                       ReaderView readerView) {
        this.taskRepository = taskRepository;
        this.employeeRepository = employeeRepository;
        this.projectRepository = projectRepository;
        this.categoryRepository = categoryRepository;
        this.attachmentService = attachmentService;
        this.currentEmployeeService = currentEmployeeService;
        this.taskMapper = taskMapper;
        this.payloadValidator = payloadValidator;
        this.projectCompletion = projectCompletion;
        this.taskAccess = taskAccess;
        this.clientRemarkGate = clientRemarkGate;
        this.readerView = readerView;
    }

    /**
     * Creates a new task.
     *
     * @param taskCreationDto DTO containing the details for the new task.
     * <p>The creator is the signed-in caller, stamped here rather than read off the payload. The
     * endpoint is role-gated, so the forgery this closes needed a role that may manage tasks
     * already; what it bought was a task recorded as somebody else's, which no client has ever
     * asked for. See {@link org.tornotron.echno_backend.common.service.CurrentEmployeeService}.
     *
     * @throws ConstraintViolationException if the payload fails its own constraints.
     * @throws org.springframework.security.access.AccessDeniedException if the caller has no
     *                                 employee record in this organization.
     * @throws ResourceNotFoundException if the project or category is not found.
     * @throws InvalidRequestException if required fields like projectId or categoryId are missing,
     *                                 or if assigned employees do not belong to the project's organization.
     * @throws DatabaseOperationException if there is an error saving the task.
     */
    @Transactional
    public TaskSimpleDto addTask(TaskCreationDto taskCreationDto, List<MultipartFile> attachments) {
        payloadValidator.requireValid(taskCreationDto);
        requireDateOrder(taskCreationDto.startDate(), taskCreationDto.endDate());
        Task task = new Task();
        task.setTitle(taskCreationDto.title());
        task.setStartDate(taskCreationDto.startDate());
        task.setDescription(taskCreationDto.description());
        task.setEndDate(taskCreationDto.endDate());
        task.setProgress(taskCreationDto.progress());
        task.setStatus(TaskStatus.valueOf(taskCreationDto.status()));

        task.setCreator(currentEmployeeService.requireCurrentEmployee("create a task"));
        if (taskCreationDto.projectId() != null) {
            var project = projectRepository.findByIdAndOrganization_Id(taskCreationDto.projectId(),TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException("Project with ID " + taskCreationDto.projectId() + " was not found in this organization"));
            task.setProject(project);
            task.setOrganization(project.getOrganization());
        } else {
            throw new InvalidRequestException("A projectId is required to create a task");
        }

        if(taskCreationDto.assigneeIds() != null && !taskCreationDto.assigneeIds().isEmpty()) {
            Set<Long> employeeIdsInTaskDto = new HashSet<>(taskCreationDto.assigneeIds());
            Organization organization = task.getProject().getOrganization();
            List<Employee> employeesInOrganization = employeeRepository.findEmployeesByOrganization_Id(organization.getId());

            Set<Long> validEmployeeIdsInOrg = employeesInOrganization.stream()
                    .map(Employee::getId)
                    .collect(Collectors.toSet());

            Set<Long> nonExistentEmployeeIds = new HashSet<>(employeeIdsInTaskDto);
            nonExistentEmployeeIds.removeAll(validEmployeeIdsInOrg);

            if (!nonExistentEmployeeIds.isEmpty()) {
                throw new InvalidRequestException("Employee IDs " + nonExistentEmployeeIds + " are not members of organization '" + organization.getOrganizationName() + "' and cannot be assigned to this task");
            }

            Set<Employee> assignees = new HashSet<>(employeeRepository.findAllById(employeeIdsInTaskDto));
            task.setAssignees(assignees);

        }

        if(taskCreationDto.categoryId() != null) {
            task.setCategory(categoryRepository.findByIdAndOrganization_Id(taskCreationDto.categoryId(),TenantContext.getCurrentOrgId())
                    .orElseThrow(() -> new ResourceNotFoundException("Category with ID " + taskCreationDto.categoryId() + " was not found in this organization")));
        } else {
            throw new InvalidRequestException("A categoryId is required to create a task");
        }

        task.setSubCategory(cleanSubCategory(taskCreationDto.subCategory()));

        if(taskCreationDto.tags() != null && !taskCreationDto.tags().isEmpty()) {
            List<String> cleanedTags = taskCreationDto.tags().stream()
                    .filter(tag -> tag != null && !tag.trim().isEmpty())
                    .map(String::trim)
                    .distinct()
                    .toList();
            task.setTags(cleanedTags);
        }

        // Checked on the task as it will be recorded, its project, creator and assignees, before it
        // is saved or any attachment is stored for it.
        taskAccess.require(AccessPermission.CREATE, TaskAccess.facts(task));

        Task savedTask = taskRepository.save(task);

        if(attachments != null && !attachments.isEmpty()) {
            List<Attachment> savedAttachments = attachmentService.uploadAttachments(attachments,"TASK", savedTask.getId(), TASKS_FOLDER);
            for(Attachment attachment : savedAttachments) {
                savedTask.addAttachment(attachment);
            }
            savedTask = taskRepository.save(savedTask);
        }

        updateProjectProgress(savedTask.getProject());

        return taskMapper.toSimpleDto(savedTask);
    }

    /**
     * Retrieves a paginated list of all tasks.
     *
     * @param pageNo   The page number to retrieve.
     * @param pageSize The number of tasks per page.
     * @return A {@link Page} of task DTOs.
     */
    @Transactional(readOnly = true)
    public Page<TaskDto> getAllTasks(int pageNo, int pageSize) {
        Pageable pageable = PageRequest.of(pageNo, pageSize, Sort.by(Sort.Direction.ASC, "id"));
        AccessFilter visible = taskAccess.filter(AccessPermission.READ);
        if (visible.isEmpty()) {
            return Page.empty(pageable);
        }
        Page<Task> tasks = visible.everything()
                ? taskRepository.findAll(pageable)
                : taskRepository.findAll(TaskAccess.admittedBy(visible), pageable);
        ReaderView.Reader reader = readerView.reader();
        return tasks.map(task -> reader.task(taskMapper.toDto(task)));
    }

    /**
     * Retrieves a page of tasks under optional project and free-text filters.
     *
     * <p>Unlike {@link #getAllTasks(int, int)} the caller keeps the {@link Page}, so the total row
     * count and the page index survive to the response and a truncated result says so. Newest
     * first, because a task list is read from the recent end.
     *
     * @param pageNo    Zero-based page index; a negative value is treated as zero.
     * @param pageSize  Rows per page, clamped to {@link UnpagedResultCap#MAX_ROWS} so one request
     *                  cannot re-create the unbounded read this endpoint exists to replace.
     * @param projectId Optional project filter; null means every project.
     * @param search    Optional case-insensitive match on title or description; blank means none.
     * @return A {@link Page} of task DTOs.
     */
    @Transactional(readOnly = true)
    public Page<TaskDto> getTasksPaginated(int pageNo, int pageSize, Long projectId, String search) {
        int page = Math.max(pageNo, 0);
        int size = Math.clamp(pageSize, 1, UnpagedResultCap.MAX_ROWS);
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id"));
        AccessFilter visible = taskAccess.filter(AccessPermission.READ);
        if (visible.isEmpty()) {
            return Page.empty(pageable);
        }
        String pattern = searchPattern(search);
        Page<Task> tasks = visible.everything()
                ? taskRepository.search(projectId, pattern, pageable)
                : taskRepository.findAll(matching(projectId, pattern).and(TaskAccess.admittedBy(visible)), pageable);
        ReaderView.Reader reader = readerView.reader();
        return tasks.map(task -> reader.task(taskMapper.toDto(task)));
    }

    /**
     * Task counts over the listing's own filters and access filter, so a caller who sees only some
     * tasks gets figures for those, and zeros when they see none (#1130).
     *
     * @param mine only the tasks the caller is assigned to
     */
    @Transactional(readOnly = true)
    public TaskStatsDto getTaskStats(Long projectId, String search, boolean mine) {
        AccessFilter visible = taskAccess.filter(AccessPermission.READ);
        Long assignee = mine ? currentEmployeeService.currentEmployee().map(Employee::getId).orElse(null) : null;
        Specification<Task> spec = visible.isEmpty() || (mine && assignee == null)
                ? (root, query, cb) -> cb.disjunction()
                : matching(projectId, searchPattern(search)).and(TaskAccess.admittedBy(visible));
        if (assignee != null) {
            spec = spec.and((root, query, cb) -> {
                Subquery<Long> assigned = query.subquery(Long.class);
                Root<Task> same = assigned.from(Task.class);
                Join<Task, Employee> member = same.join("assignees");
                assigned.select(same.get("id"))
                        .where(cb.equal(same.get("id"), root.get("id")), cb.equal(member.get("id"), assignee));
                return cb.exists(assigned);
            });
        }
        LocalDateTime startOfToday = LocalDate.now(siteClock).atStartOfDay();
        Map<TaskStatus, Long> byStatus = SpecificationAggregates.tally(TaskStatus.class);
        long total = 0;
        long overdue = 0;
        long completed = 0;
        for (Tuple row : SpecificationAggregates.groupBy(entityManager, Task.class, spec,
                new SpecificationAggregates.Shape<>() {
                    @Override
                    public List<Expression<?>> groups(Root<Task> root, CriteriaBuilder cb) {
                        return List.of(root.get("status"));
                    }

                    @Override
                    public List<Expression<?>> measures(Root<Task> root, AbstractQuery<?> query, CriteriaBuilder cb) {
                        // A task at 100% progress is complete whatever its status says.
                        Path<Double> progress = root.get("progress");
                        return List.of(cb.count(root),
                                cb.sum(cb.<Integer>selectCase()
                                        .when(cb.and(cb.lessThan(root.<LocalDateTime>get("endDate"), startOfToday),
                                                cb.or(cb.isNull(progress), cb.lessThan(progress, 100.0))), 1)
                                        .otherwise(0)),
                                cb.sum(cb.<Integer>selectCase()
                                        .when(cb.greaterThanOrEqualTo(progress, 100.0), 1)
                                        .otherwise(0)));
                    }
                })) {
            TaskStatus status = (TaskStatus) row.get(0);
            long count = SpecificationAggregates.asLong(row.get(1));
            SpecificationAggregates.add(byStatus, status, count);
            total += count;
            if (status == TaskStatus.completed) {
                completed += count;
            } else {
                overdue += SpecificationAggregates.asLong(row.get(2));
                completed += SpecificationAggregates.asLong(row.get(3));
            }
        }
        return new TaskStatsDto(total,
                SpecificationAggregates.breakdown(TaskStatus.class, byStatus, Enum::name),
                byStatus.getOrDefault(TaskStatus.upcoming, 0L) + byStatus.getOrDefault(TaskStatus.onGoing, 0L),
                overdue,
                completed);
    }

    /**
     * Builds a lower-cased {@code %...%} LIKE pattern for a search term, or null when there is no
     * term to match on. Wildcards the user typed are escaped so a bare {@code %} matches a literal
     * percent sign rather than every row.
     *
     * @param value The raw search term.
     * @return The LIKE pattern, or null when the term is absent or blank.
     */
    private static String searchPattern(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String escaped = value.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /**
     * Counts the tasks the caller may read by stage, as the site progress report shows them: the
     * same tasks the report lists, so the figures match the table under them.
     *
     * @return {@code COMPLETED}, {@code IN_PROGRESS} and {@code NOT_STARTED} to task count; the three
     * add up to the number of tasks. See {@link TaskRepository#countByStage()} for the rule.
     */
    @Transactional(readOnly = true)
    public Map<String, Long> countTasksByStage() {
        return new TaskStageCounter(taskRepository).count(taskAccess.filter(AccessPermission.READ));
    }

    /**
     * A page of the tasks on some projects of the caller's organization, for the PDF report narrowed
     * to those projects (#1105). Not narrowed to the tasks the caller may read: a report on a project
     * is open to readers who hold no tasks permission, such as a client or owner, and the projects it
     * covers are decided with the report.
     *
     * @param projectIds the projects whose tasks are listed; none lists nothing
     */
    @Transactional(readOnly = true)
    public Page<TaskDto> getTasksOnProjectsForReport(Collection<Long> projectIds, int pageNo, int pageSize) {
        Pageable pageable = PageRequest.of(pageNo, pageSize, Sort.by(Sort.Direction.ASC, "id"));
        ReaderView.Reader reader = readerView.reader();
        return taskRepository.findAll(onProjects(TenantContext.getCurrentOrgId(), projectIds), pageable)
                .map(task -> reader.task(taskMapper.toDto(task)));
    }

    /** {@link #countTasksByStage()} over the tasks {@link #getTasksOnProjectsForReport} lists. */
    @Transactional(readOnly = true)
    public Map<String, Long> countTasksByStageOnProjects(Collection<Long> projectIds) {
        return new TaskStageCounter(taskRepository).count(onProjects(TenantContext.getCurrentOrgId(), projectIds));
    }

    /** The tasks of one organization on some of its projects; nothing when no project is named. */
    public static Specification<Task> onProjects(Long organizationId, Collection<Long> projectIds) {
        return (task, query, cb) -> projectIds == null || projectIds.isEmpty()
                ? cb.disjunction()
                : cb.and(cb.equal(task.get("organization").get("id"), organizationId),
                        task.get("project").get("id").in(projectIds));
    }

    /**
     * Retrieves a single task by its ID.
     *
     * @param id The ID of the task to retrieve.
     * @return The task DTO.
     * @throws ResourceNotFoundException if no task with the given ID is found.
     */
    @Transactional(readOnly = true)
    public TaskDto getATask(Long id) {
        return readerView.reader().task(taskMapper.toDto(requireTask(id, AccessPermission.READ)));
    }

    @Transactional(readOnly = true)
    public List<TaskDto> getTasksByProjectId(Long projectId) {
        AccessFilter visible = taskAccess.filter(AccessPermission.READ);
        if (visible.isEmpty()) {
            return List.of();
        }
        List<Task> tasks = visible.everything()
                ? taskRepository.findAllByProject_IdAndOrganization_Id(projectId, TenantContext.getCurrentOrgId())
                : taskRepository.findAll(matching(projectId, null).and(TaskAccess.admittedBy(visible)));
        ReaderView.Reader reader = readerView.reader();
        return tasks.stream()
                .map(task -> reader.task(taskMapper.toDto(task)))
                .collect(Collectors.toList());
    }

    /**
     * Partially updates an existing task.
     *
     * @param updates A map of fields to update.
     * @param id      The ID of the task to update.
     * @throws ResourceNotFoundException if no task with the given ID is found.
     */
    @Transactional
    public TaskSimpleDto partialUpdateATask(Map<String,Object> updates,Long id,List<MultipartFile> attachments, String entityType) {
        Task task = requireTask(id, AccessPermission.EDIT);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.TASK, task.getId());
        partialUpdateATask(updates, task);
        // An edit can change the assignees, and must not move the task out of what the caller may
        // edit.
        taskAccess.require(AccessPermission.EDIT, TaskAccess.facts(task));

        if (attachments != null) {
            for (MultipartFile att:attachments) {
                Attachment attachment = attachmentService.uploadAttachment(att,entityType,id,TASKS_FOLDER);
                task.addAttachment(attachment);
            }
        }

       Task savedTask = taskRepository.save(task);
       updateProjectProgress(savedTask.getProject());
       return taskMapper.toSimpleDto(savedTask);
    }

    private void partialUpdateATask(Map<String, Object> updates, Task task) {
        updates.forEach((key,value) -> {
            switch (key) {
                case "title":
                    task.setTitle((String) value);
                    break;
                case "description":
                    task.setDescription((String) value);
                    break;
                case "startDate":
                    task.setStartDate(requireDate("startDate", value));
                    break;
                case "endDate":
                    task.setEndDate(requireDate("endDate", value));
                    break;
                case "progress":
                    if (value == null) {
                        task.setProgress(null);
                    } else if (value instanceof Number) {
                        task.setProgress(((Number) value).doubleValue());
                    }
                    break;
                case "status":
                    task.setStatus(requireStatus(value));
                    break;
                case "tags":
                    updateTags(value, task);
                    break;
                case "assigneeIds":
                    task.setAssignees(resolveAssignees(value));
                    break;
                case "categoryId":
                    task.setCategory(resolveCategory(value));
                    break;
                case "subCategory":
                    task.setSubCategory(readSubCategory(value));
                    break;
                default:
                    PartialUpdateKeys.reportUnknown(log, "task", task.getId(), key,
                            DELIBERATELY_DROPPED_UPDATE_KEYS);
                    break;
            }
        });
        // Checked only when the update touches a date, so an older task saved without dates can
        // still have its title or status changed.
        if (updates.containsKey("startDate") || updates.containsKey("endDate")) {
            if (task.getStartDate() == null || task.getEndDate() == null) {
                throw new InvalidRequestException("A task needs both a start date and an end date");
            }
            requireDateOrder(task.getStartDate(), task.getEndDate());
        }
    }

    /**
     * Reads a date key of a partial task update, refusing a null. A task's dates are what the
     * Schedule tab draws and counts, and one saved without them used to drop off the chart while
     * still being counted beside it (ClickUp 14zdkkvzx56).
     */
    private static LocalDateTime requireDate(String key, Object value) {
        if (value == null) {
            throw new InvalidRequestException("A task must have a " + key + "; " + key + " cannot be cleared");
        }
        return DateConversion.parseLocalDateTime(value);
    }

    private static void requireDateOrder(LocalDateTime start, LocalDateTime end) {
        if (start != null && end != null && end.isBefore(start)) {
            throw new InvalidRequestException("The end date " + end.toLocalDate()
                    + " is before the start date " + start.toLocalDate());
        }
    }

    /**
     * Reads the {@code status} key of a partial task update.
     *
     * <p>Null is refused rather than applied. {@code Task.status} is a {@code NOT NULL} column, so
     * clearing it cannot be written; before this refusal existed the branch reached
     * {@code TaskStatus.valueOf(null)} and answered 500. See #645.
     *
     * @param value The raw map value.
     * @return The parsed status.
     * @throws InvalidRequestException if the value is null.
     */
    private TaskStatus requireStatus(Object value) {
        if (value == null) {
            throw new InvalidRequestException("A task must have a status; status cannot be cleared");
        }
        return TaskStatus.valueOf((String) value);
    }


    /**
     * Resolves the replacement assignee set for a task update.
     *
     * <p>The list is the whole set, not an addition: the client sends every assignee the task
     * should end up with, so a shorter list unassigns and an empty one or a null clears the task.
     * That is the shape the edit form already submits.
     *
     * <p>Everyone named has to be an employee of the caller's organization, which is checked in one
     * query rather than by trusting the ids. Reassignment used to be dropped here in silence, so an
     * id belonging to another tenant reaching a task is the failure worth being loud about.
     *
     * @param value The raw {@code assigneeIds} value from the update map.
     * @return The employees to assign, empty when the caller sent nothing to assign.
     * @throws InvalidRequestException if the value is not a list of ids, or names anyone who is not
     *                                 an employee of this organization.
     */
    private Set<Employee> resolveAssignees(Object value) {
        if (value == null) {
            return new HashSet<>();
        }
        if (!(value instanceof List<?> rawIds)) {
            throw new InvalidRequestException("assigneeIds must be provided as a list of employee ids");
        }
        if (rawIds.isEmpty()) {
            return new HashSet<>();
        }

        Set<Long> requested = new LinkedHashSet<>();
        for (Object rawId : rawIds) {
            if (!(rawId instanceof Number number)) {
                throw new InvalidRequestException("Each assignee id must be a number");
            }
            requested.add(number.longValue());
        }

        List<Employee> found = employeeRepository.findAllByIdInAndOrganizationId(
                requested, TenantContext.getCurrentOrgId());
        if (found.size() != requested.size()) {
            Set<Long> missing = new LinkedHashSet<>(requested);
            found.forEach(employee -> missing.remove(employee.getId()));
            throw new InvalidRequestException("Employee IDs " + missing
                    + " are not members of this organization and cannot be assigned to this task");
        }
        return new HashSet<>(found);
    }

    /**
     * Resolves the category a task update moves the task to.
     *
     * <p>Clearing is refused rather than allowed: {@code addTask} insists on a category, so a task
     * with none is a state creation cannot produce and nothing downstream expects.
     *
     * @param value The raw {@code categoryId} value from the update map.
     * @return The category to set.
     * @throws InvalidRequestException if the value is null or not a number.
     * @throws ResourceNotFoundException if no such category exists in this organization.
     */
    private Category resolveCategory(Object value) {
        if (value == null) {
            throw new InvalidRequestException("A task must have a category; categoryId cannot be cleared");
        }
        if (!(value instanceof Number number)) {
            throw new InvalidRequestException("categoryId must be a number");
        }
        Long categoryId = number.longValue();
        return categoryRepository.findByIdAndOrganization_Id(categoryId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Category with ID " + categoryId + " was not found in this organization"));
    }

    /**
     * Reads the {@code subCategory} key of a partial task update: text, with null or blank
     * clearing it.
     *
     * @throws InvalidRequestException if the value is not text or is longer than the column.
     */
    private String readSubCategory(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new InvalidRequestException("subCategory must be text");
        }
        return cleanSubCategory(text);
    }

    /** Trims a sub-category, maps blank to none, and refuses one longer than the column. */
    private static String cleanSubCategory(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.length() > 255) {
            throw new InvalidRequestException("subCategory must be at most 255 characters");
        }
        return trimmed;
    }

    private void updateTags(Object rawTags, Task task) {
        if (rawTags == null) {
            task.setTags(null);
            return;
        }
        if (!(rawTags instanceof List<?>)) {
            throw new InvalidRequestException("Tags must be provided as a list of strings");
        }

        List<?> tagValues = (List<?>) rawTags;
        List<String> cleanedTags = tagValues.stream()
                .map(tag -> {
                    if (tag == null) {
                        return null;
                    }
                    if (!(tag instanceof String)) {
                        throw new InvalidRequestException("Each tag must be a string value");
                    }
                    String trimmedTag = ((String) tag).trim();
                    return trimmedTag.isEmpty() ? null : trimmedTag;
                })
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());

        task.setTags(cleanedTags);
    }

    /**
     * Updates multiple tasks in a batch.
     *
     * @param updates A list of DTOs containing the updates for each task.
     */
    @Transactional
    public void batchUpdateTasks(List<TaskPatchDto> updates) {
        List<Long> taskIds = updates.stream().map(TaskPatchDto::id).collect(Collectors.toList());
        // A task the caller may not read is skipped as a missing one is, and one they may read but
        // not edit refuses the whole batch before anything is changed.
        List<Task> tasks = taskRepository.findAllById(taskIds).stream()
                .filter(task -> taskAccess.allows(AccessPermission.READ, TaskAccess.facts(task)))
                .toList();
        tasks.forEach(task -> taskAccess.require(AccessPermission.EDIT, TaskAccess.facts(task)));
        tasks.forEach(task -> clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.TASK, task.getId()));

        Map<Long, Task> taskMap = tasks.stream().collect(Collectors.toMap(Task::getId, task -> task));

        updates.forEach(update -> {
            Task task = taskMap.get(update.id());
            if (task != null) {
                partialUpdateATask(update.updates(), task);
                taskAccess.require(AccessPermission.EDIT, TaskAccess.facts(task));
            }
        });

        taskRepository.saveAll(tasks);

        tasks.stream()
                .map(Task::getProject)
                .distinct()
                .forEach(this::updateProjectProgress);
    }

    /**
     * Deletes a task by its ID.
     *
     * @param id The ID of the task to delete.
     * @throws ResourceNotFoundException if no task with the given ID is found.
     */
    @Transactional
    public void deleteATask(Long id) {
        Task task = requireTask(id, AccessPermission.DELETE);
        clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.TASK, task.getId());
        Project project = task.getProject();
        taskRepository.deleteByIdAndOrganization_Id(id,TenantContext.getCurrentOrgId());
        taskRepository.flush();
        updateProjectProgress(project);
    }

    /**
     * Brings the project in line with its tasks after one of them changed: its progress, and
     * whether it is completed (see {@link ProjectCompletion}).
     */
    private void updateProjectProgress(Project project) {
        List<Task> tasks = taskRepository.findByProject_Id(project.getId());
        Double progress = ProjectProgressCalculator.calculate(tasks);
        project.setProgress(progress);
        projectCompletion.reconcile(project, tasks);
        projectRepository.save(project);
    }

    /**
     * The task, when the caller may read it and act on it this way. One the caller may not read is
     * reported missing, as one in another organization is.
     */
    private Task requireTask(Long id, String action) {
        Task task = taskRepository.findByIdAndOrganization_Id(id, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> taskNotFound(id));
        RecordFacts facts = TaskAccess.facts(task);
        if (!taskAccess.allows(AccessPermission.READ, facts)) {
            throw taskNotFound(id);
        }
        if (!AccessPermission.READ.equals(action)) {
            taskAccess.require(action, facts);
        }
        return task;
    }

    private static ResourceNotFoundException taskNotFound(Long id) {
        return new ResourceNotFoundException("Task with ID " + id + " was not found in this organization");
    }

    /**
     * The condition {@link TaskRepository#search} states, for a query narrowed by the access filter:
     * an optional project and an optional lower-cased LIKE pattern on title or description.
     */
    private static Specification<Task> matching(Long projectId, String pattern) {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            if (projectId != null) {
                all.add(cb.equal(root.get("project").get("id"), projectId));
            }
            if (pattern != null) {
                all.add(cb.or(
                        cb.like(cb.lower(root.get("title")), pattern, '\\'),
                        cb.like(cb.lower(root.get("description")), pattern, '\\')));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

}
