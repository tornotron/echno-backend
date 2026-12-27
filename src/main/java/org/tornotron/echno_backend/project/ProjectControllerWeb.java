package org.tornotron.echno_backend.project;

import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.project.dto.ProjectActivityDto;
import org.tornotron.echno_backend.project.enums.ProjectCreationStatus;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springdoc.core.annotations.ParameterObject;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQuery20;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.history.dto.StatusTransitionDto;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.project.dto.ProjectCreationDto;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.project.dto.ProjectSimpleDto;
import org.tornotron.echno_backend.project.dto.ProjectStatsDto;
import org.tornotron.echno_backend.project.dto.ProjectSummaryDto;

import java.util.List;
import java.util.Map;
import org.tornotron.echno_backend.project.dto.ProjectUpdateFieldsDto;

/**
 * Project endpoints for the web client. Each endpoint needs the projects permission named for its
 * action on the access matrix (read, create, edit or delete), and a project outside what the
 * caller's roles reach reads as not found. The starting roles give read to every member and the
 * changes to the system admin and the project manager, which is what the role guards here gave
 * before; {@code ProjectAccessEquivalenceIT} holds every role to that.
 *
 * <p>The history below is of the role guards these endpoints carried before the move.
 *
 * <p>The read guards used to read {@code isMemberOfCurrentTenant() or
 * hasAnyOrgRoleForCurrentTenant('system-admin','project-manager')}, added by {@code eec6c37} so a
 * role-holder who is not recorded as a member could read what they were already allowed to write.
 * The second clause could never decide anything. Both sides open on
 * {@code TenantContext.getCurrentOrgId()}, and {@code TenantFilter} sets that only after
 * confirming an {@code ORG_MEMBER_} authority for the organization, whether it comes from the
 * {@code X-Organization-Id} header or is inferred from a sole membership. A caller holding
 * {@code ORG_7_ROLE_system-admin} and no {@code ORG_MEMBER_7} therefore reaches the controller
 * with no organization in force, and both clauses return false. The guard was one-part behaviour
 * wearing a two-part expression, which is what #709 recorded.
 *
 * <p>So the clause is gone rather than turned into an {@code and}: an {@code and} would narrow
 * these reads to role-holders and shut out the ordinary members they exist for.
 * {@code TenantFilterTest.theRoleGuardCannotSucceedWhereTheMembershipGuardFails} pins the
 * invariant that makes the removal a no-op, so if tenant resolution is ever widened to accept a
 * role authority, that test fails first and this decision is revisited rather than silently
 * reversed. The underlying question of whether a role-holder who is not a member should be able
 * to resolve a tenant at all is a change to the security model, not to a controller, and is
 * tracked separately.
 */
@RestController
@RequestMapping("/api/v1/project/web")
@Validated
@Tag(
        name = "Projects",
        description = "Web-client twin of the project endpoints. Adds employee membership management "
                + "(add/remove/list by project or by employee) alongside the same create, read, "
                + "update and delete operations as the base project API. Each endpoint needs the "
                + "projects permission named for its action (read, create, edit or delete), and a "
                + "project outside the caller's scope reads as not found."
)
public class ProjectControllerWeb {

    private final ProjectService service;

    private final JsonPartBinder jsonPartBinder;
    /** Logger for this class. */
    private static final Logger logger = LoggerFactory.getLogger(ProjectControllerWeb.class);

    /**
     * Constructs a ProjectController with the given ProjectService.
     *
     * @param service The service to handle project-related business logic.
     */
    public ProjectControllerWeb(ProjectService service, JsonPartBinder jsonPartBinder) {
        this.service = service;
        this.jsonPartBinder = jsonPartBinder;
    }

    /**
     * Creates a new project.
     *
     * param projectDto DTO containing the details for the new project.
     * @return A {@link ResponseEntity} with the created project's simple DTO and HTTP status 201 (Created).
     */

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('projects', 'create')")
    @Operation(
            summary = "Create a project",
            description = "Creates a project from a multipart request. The data part carries the "
                    + "project details as JSON and the optional attachments part carries supporting "
                    + "files. Returns the created project as a simple view."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Project created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid project JSON, or a field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to projects")
    })
    public ResponseEntity<ProjectSimpleDto> createProject(
            @Parameter(schema = @Schema(implementation = ProjectCreationDto.class))
            @RequestPart("data") String data,
            @RequestParam(value = "attachments", required = false) List<MultipartFile> attachments) throws JsonProcessingException {
        ProjectCreationDto dto = jsonPartBinder.read(data, ProjectCreationDto.class);
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addProject(dto, attachments));
    }
    /**
     * Lists the current tenant's projects as a bare array, capped rather than paged.
     *
     * <p>This used to accept {@code pageNo} and {@code pageSize} defaulting to the first ten rows
     * and then answer with {@code page.getContent()}, so a caller that passed no parameters, which
     * is every caller the web client has, received ten projects and no indication that more
     * existed. Most of those callers are project pickers in forms, so the effect was that a user
     * could not select their own project unless it happened to hold one of the ten lowest ids, and
     * the dropdown looked complete while doing it.
     *
     * <p>It now answers with the shared page envelope (echno-backend #918), so the totals travel
     * with the rows and nothing is truncated silently. A caller that names no page size gets up to
     * {@link PageQueryLookup#PAGE_SIZE} rows and reads {@code totalPages} for the rest.
     *
     * @param page Page index and page size; 500 rows when no size is named.
     * @return A {@link ResponseEntity} containing one page of project DTOs.
     */
    @GetMapping()
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "List projects",
            description = "Returns the current tenant's projects one page at a time, paged in the "
                    + "database. With no page size named, a page holds up to 500 rows; read "
                    + "totalPages for the rest."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of projects returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects")
    })
    public ResponseEntity<PageResponse<ProjectDto>> readAllProjects(@Valid PageQueryLookup page) {
        logger.info("All Projects Retrieved Successfully");
        return ResponseEntity.ok(PageResponse.of(service.getAllProjects(page.getPageNo(), page.getPageSize())));
    }

    /**
     * Lists projects as a real {@link Page}, with the paging metadata intact.
     *
     * <p>The honest counterpart to {@link #readAllProjects}: a caller gets {@code totalElements},
     * {@code totalPages} and the page index alongside the content, so a truncated result describes
     * itself. Deliberately the same shape as {@code GET /tasks/web/paginated}; consistency between
     * the two listings matters more than either choice would in isolation.
     *
     * @param pageQuery Page index and page size, bounded by {@link PageQuery}.
     * @param search   Optional case-insensitive match on the project name.
     * @return A {@link ResponseEntity} containing the page of project DTOs.
     */
    @GetMapping("/paginated")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "List projects, paginated and filtered",
            description = "Returns a single page of projects with the paging metadata included, "
                    + "optionally filtered by a free-text search on the project name. pageSize is "
                    + "clamped to 500."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of projects returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects")
    })
    public ResponseEntity<PageResponse<ProjectDto>> readAllProjectsPaginated(
            @Valid @ParameterObject PageQuery20 pageQuery,
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(PageResponse.of(service.getProjectsPaginated(pageQuery.getPageNo(), pageQuery.getPageSize(), search)));
    }

    /**
     * Retrieves a page of projects as summaries, for a list that does not read their contents.
     *
     * <p>The same projects, the same order and the same paging as {@link #readAllProjectsPaginated},
     * with every scalar field of the full project view and none of its collections. Progress means
     * what it means on the full view: it is read for the whole page in one aggregate rather than by
     * loading each project's tasks, so a table of project names no longer walks the tenant's tasks,
     * issues, assignees and attachments to render itself.
     *
     * <p>It is an addition, not a replacement. {@link #readAllProjectsPaginated} is unchanged and
     * still returns the full DTO, so nothing moves until a caller chooses to move.
     *
     * @param pageQuery Page index and page size, bounded by {@link PageQuery}.
     * @param search   Optional case-insensitive match on the project name.
     * @return A {@link ResponseEntity} containing the page of project summaries.
     */
    @GetMapping("/summary")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "List projects as summaries, paginated and filtered",
            description = "Returns a single page of projects carrying every scalar field of the "
                    + "full project view and none of its collections: no team, no tasks, no "
                    + "attachments. Progress is the same figure the full view reports. Use this "
                    + "for lists and tables; use the full listing when the response is read for "
                    + "its contents. pageSize is clamped to 500."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of project summaries returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects")
    })
    public ResponseEntity<PageResponse<ProjectSummaryDto>> readAllProjectSummaries(
            @Valid @ParameterObject PageQuery20 pageQuery,
            @RequestParam(required = false) String search,
            @Parameter(description = "Only projects in this status.")
            @RequestParam(required = false) ProjectCreationStatus status) {
        return ResponseEntity.ok(PageResponse.of(service.getProjectsSummaryPaginated(
                pageQuery.getPageNo(), pageQuery.getPageSize(), search, status)));
    }

    @GetMapping("/stats")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "Get project figures",
            description = "Headline figures for every project the caller can see that matches the search, counted on "
                    + "the server over the same access filter as the listing: total, counts by status, active (open "
                    + "or approved), completed (completed or closed), distinct cities, the workforce on their teams "
                    + "and the average progress. A caller limited to some projects gets figures for those only."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Figures returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects")
    })
    public ResponseEntity<ProjectStatsDto> readProjectStats(
            @Parameter(description = "Case-insensitive match on the project name.")
            @RequestParam(required = false) String search) {
        return ResponseEntity.ok(service.getProjectStats(search));
    }

    @GetMapping("/stats/activity")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "Get projects started and completed over time",
            description = "Counts over the same access filter and search as the listing: the twelve months of "
                    + "year, or with month the weeks of that month. year defaults to the current one."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Figures returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "year or month out of range"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects")
    })
    public ResponseEntity<ProjectActivityDto> readProjectActivity(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer month) {
        return ResponseEntity.ok(service.getProjectActivity(search, year, month));
    }

    /**
     * Retrieves a single project by its ID.
     *
     * @param id The ID of the project to retrieve.
     * @return A {@link ResponseEntity} containing the project DTO and HTTP status 200 (OK).
     */
    @GetMapping("{id}")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "Get a project by id",
            description = "Returns a single project including its assigned employees and attachments."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Project found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<?> readAProject(@PathVariable Long id) {
        ProjectDto project = service.getAProject(id);
        return new ResponseEntity<>(project,HttpStatus.OK);
    }

    /**
     * Reads a project's status trail.
     *
     * @param id        The ID of the project whose trail to read.
     * @param pageQuery The page bounds.
     * @return A {@link ResponseEntity} containing a page of trail entries and HTTP status 200 (OK).
     */
    @GetMapping("{id}/status-history")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "Read a project's status trail",
            description = "Returns a page of the project's status entries, newest first: what it "
                    + "moved from, what it moved to, when, by whom, and whether the status was set "
                    + "when the project was created or changed afterwards. Approval is the "
                    + "transition that carries behaviour, since it draws up the project's "
                    + "compliance inspections, so this is where to read who approved a project and "
                    + "when. Entries begin where recording began: a project created before the "
                    + "trail existed carries a single BASELINE entry naming the status it was "
                    + "observed to hold at that moment, with no actor and no earlier status, "
                    + "because nothing else can truthfully be said about a history nobody recorded."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of status entries returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<PageResponse<StatusTransitionDto>> readStatusHistory(
            @PathVariable Long id,
            @Valid @ParameterObject PageQuery20 pageQuery) {
        return new ResponseEntity<>(
                PageResponse.of(service.getStatusHistory(id, pageQuery.getPageNo(), pageQuery.getPageSize())),
                HttpStatus.OK);
    }

    /**
     * Partially updates an existing project.
     *
     * @param id      The ID of the project to update.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @PatchMapping(value = "{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('projects', 'edit')")
    @Operation(
            summary = "Partially update a project",
            description = "Applies field updates from a multipart request. The data part carries the "
                    + "changed fields as JSON and the optional attachments part adds files under the "
                    + "given entityType."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Project updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid JSON, or a field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<ProjectSimpleDto> partialUpdateAProject(
            @Parameter(schema = @Schema(implementation = ProjectUpdateFieldsDto.class))
            @RequestPart(value = "data", required = false) String data,
            @PathVariable Long id,
            @RequestParam(value = "attachments", required = false) List<MultipartFile> attachments,
            @RequestParam(value = "entityType", required = false,defaultValue = "PROJECT_ATTACHMENTS") String entityType) throws JsonProcessingException
     {
        Map<String, Object> updates = jsonPartBinder.readUpdates(data);
        return ResponseEntity.status(HttpStatus.OK).body(service.partialUpdateAProject(updates,id,attachments,entityType));
    }

//    /**
//     * Updates multiple projects in a batch.
//     *
//     * @param updates A list of DTOs containing the updates for each project.
//     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
//     */
//    @PatchMapping("/batch")
//    public ResponseEntity<ApiResponse> batchUpdateProjects(@Valid @RequestBody List<ProjectPatchDto> updates) {
//        service.batchUpdateProjects(updates);
//        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Batch update successful"));
//    }

    /**
     * Deletes a project by its ID.
     *
     * @param id The ID of the project to delete.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @DeleteMapping("{id}")
    @PreAuthorize("@access.can('projects', 'delete')")
    @Operation(
            summary = "Delete a project",
            description = "Deletes the project with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Project deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<ApiResponse> deleteProject(@PathVariable Long id) {
        service.deleteAProject(id);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Project with id: "+id+" has been deleted"));
    }

    @PostMapping("{projectId}/employees/{employeeId}")
    @PreAuthorize("@access.can('projects', 'create')")
    @Operation(
            summary = "Add an employee to a project",
            description = "Assigns the given employee to the given project's team."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee added, updated project team returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project or employee with the given id")
    })
    public ResponseEntity<List<EmployeeDto>> addEmployeeToProject(@PathVariable Long projectId, @PathVariable Long employeeId) {
        return ResponseEntity.status(HttpStatus.OK).body(service.addEmployeeToProject(projectId, employeeId));
    }

    @DeleteMapping("{projectId}/employees/{employeeId}")
    @PreAuthorize("@access.can('projects', 'delete')")
    @Operation(
            summary = "Remove an employee from a project",
            description = "Removes the given employee from the given project's team."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee removed"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project or employee with the given id")
    })
    public ResponseEntity<ApiResponse> removeEmployeeFromProject(@PathVariable Long projectId, @PathVariable Long employeeId) {
        service.removeEmployeeFromProject(projectId, employeeId);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Employee removed from project"));
    }

    @GetMapping("{projectId}/employees")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "List a project's employees",
            description = "Returns the employees assigned to the given project."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employees returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<PageResponse<EmployeeDto>> getEmployeesByProjectId(@PathVariable Long projectId,
                                                                         @Valid PageQueryLookup page) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(PageResponse.ofList(service.getEmployeesByProjectId(projectId), page));
    }

    @GetMapping("employees/{employeeId}")
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "List an employee's projects",
            description = "Returns the projects the given employee is assigned to."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Projects returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<PageResponse<ProjectDto>> getProjectsByEmployeeId(@PathVariable Long employeeId,
                                                                        @Valid PageQueryLookup page) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(PageResponse.ofList(service.getProjectsByEmployeeId(employeeId), page));
    }

}
