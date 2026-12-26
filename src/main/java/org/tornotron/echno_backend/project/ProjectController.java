package org.tornotron.echno_backend.project;

import org.tornotron.echno_backend.project.dto.ProjectActivityDto;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springdoc.core.annotations.ParameterObject;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.project.dto.ProjectCreationDto;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.project.dto.ProjectPatchDto;
import org.tornotron.echno_backend.project.dto.ProjectSimpleDto;
import org.tornotron.echno_backend.project.dto.ProjectStatsDto;

import java.util.List;
import java.util.Map;

/**
 * REST controller for managing projects.
 * Provides endpoints for creating, reading, updating, and deleting projects.
 */
@RestController
@RequestMapping("/api/v1/project")
@Validated
@Tag(
        name = "Projects",
        description = "Construction projects and their team assignments. Endpoints cover creating a "
                + "project with attachments, browsing and reading projects, batch updates, deletion, "
                + "and adding or removing the employees assigned to a project. Access follows the "
                + "organization roles of the /web twin, endpoint for endpoint."
)
public class ProjectController {

    private final ProjectService service;
    private final JsonPartBinder jsonPartBinder;
    /** Logger for this class. */
    private static final Logger logger = LoggerFactory.getLogger(ProjectController.class);

    /**
     * Constructs a ProjectController with the given ProjectService.
     *
     * @param service The service to handle project-related business logic.
     * @param jsonPartBinder Reads and validates the JSON part of a multipart request.
     */
    public ProjectController(ProjectService service, JsonPartBinder jsonPartBinder) {
        this.service = service;
        this.jsonPartBinder = jsonPartBinder;
    }

    /**
     * Creates a new project.
     *
     *  projectDto DTO containing the details for the new project.
     * @return A {@link ResponseEntity} with the created project's simple DTO and HTTP status 201 (Created).
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('projects', 'create')")
    @Operation(
            summary = "Create a project",
            description = "Creates a project from a multipart request. The data part carries the project "
                    + "details as JSON and the optional attachments part carries supporting files. "
                    + "Returns the created project as a simple view without its tasks or team."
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
     * Retrieves a paginated list of all projects.
     *
     * @param pageQuery Page index and page size, bounded by {@link PageQuery}.
     * @return A {@link ResponseEntity} containing the list of project DTOs and HTTP status 200 (OK).
     */
    @GetMapping
    @PreAuthorize("@access.can('projects', 'read')")
    @Operation(
            summary = "List projects",
            description = "Returns a single page of projects. The pageNo and pageSize parameters control "
                    + "paging; only the page content is returned, without paging metadata."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of projects returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects")
    })
    public ResponseEntity<PageResponse<ProjectDto>> readAllProjects(@Valid @ParameterObject PageQuery pageQuery) {
          Page<ProjectDto> projects = service.getAllProjects(pageQuery.getPageNo(),pageQuery.getPageSize());
          logger.info("All Projects Retrieved Successfully");
        return new ResponseEntity<>(PageResponse.of(projects),HttpStatus.OK);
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
            description = "Returns a single project including its team, tasks, attachments and progress."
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
     * Updates multiple projects in a batch.
     *
     * @param updates A list of DTOs containing the updates for each project.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @PatchMapping("/batch")
    // No /web twin; guarded as the web single-project update is, and the service asks about every
    // project in the batch.
    @PreAuthorize("@access.can('projects', 'edit')")
    @Operation(
            summary = "Batch update projects",
            description = "Applies partial updates to several projects in one call. Each entry names a "
                    + "project id and the map of fields to change on that project. If the caller may not "
                    + "edit one of the projects, none of them is changed."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Batch update applied"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "One of the update entries failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to projects, or may not edit one of the projects in the batch")
    })
    public ResponseEntity<ApiResponse> batchUpdateProjects(@Valid @RequestBody List<ProjectPatchDto> updates) {
        service.batchUpdateProjects(updates);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Batch update successful"));
    }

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

    /**
     * Retrieves the organization ID for a given project ID.
     *
     * @param id The ID of the project.
     * @return A {@link ResponseEntity} containing the organization ID and HTTP status 200 (OK).
     */
    @GetMapping("{id}/organization")
    // No /web twin; guarded as the web project reads are.
    @PreAuthorize("@orgSecurity.isMemberOfCurrentTenant()")
    @Operation(
            summary = "Get the organization id for a project",
            description = "Returns the id of the organization that owns the given project."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Organization id returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller is not a member of the current tenant"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<Long> getOrganizationIdByProjectId(@PathVariable Long id) {
        Long organizationId = service.getOrganizationIdByProjectId(id);
        return new ResponseEntity<>(organizationId, HttpStatus.OK);
    }

    @PostMapping("{projectId}/employees/{employeeId}")
    @PreAuthorize("@access.can('projects', 'create')")
    @Operation(
            summary = "Assign an employee to a project",
            description = "Adds the given employee to the project team and returns the project's updated "
                    + "list of assigned employees."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee assigned, updated team returned"),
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
            description = "Removes the given employee from the project team."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee removed from the project"),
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
            summary = "List the employees on a project",
            description = "Returns the employees currently assigned to the given project, one page at a "
                    + "time, ordered by name."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Assigned employees returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read projects"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<PageResponse<EmployeeDto>> getEmployeesByProjectId(
            @PathVariable Long projectId, @Valid @ParameterObject PageQuery pageQuery) {
        return ResponseEntity.status(HttpStatus.OK).body(PageResponse.of(service.getEmployeesByProjectId(
                projectId, pageQuery.getPageNo(), pageQuery.getPageSize())));
    }
}