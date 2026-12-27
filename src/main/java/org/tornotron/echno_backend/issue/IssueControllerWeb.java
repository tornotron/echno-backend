package org.tornotron.echno_backend.issue;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageQueryLookup;
import org.tornotron.echno_backend.common.pagination.PageResponse;
import org.tornotron.echno_backend.common.payload.JsonPartBinder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.issue.dto.IssueCreationDto;
import org.tornotron.echno_backend.issue.dto.IssueDto;
import org.tornotron.echno_backend.issue.dto.IssueSimpleDto;
import org.tornotron.echno_backend.issue.dto.IssueStatsDto;
import org.tornotron.echno_backend.common.response.ApiResponse;

import java.util.List;
import java.util.Map;
import org.tornotron.echno_backend.issue.dto.IssueUpdateFieldsDto;

@RestController
@Validated
@RequestMapping("/api/v1/issues/web")
@Tag(
        name = "Issues",
        description = "Web-client twin of the issue endpoints. Adds unpaginated and paginated listing "
                + "with search/status/type filters, dashboard stats, and lookups by project or task, "
                + "alongside the same create, update and delete operations as the base issue API. "
                + "Reads need issues:read, which every member holds; creating, updating and deleting an "
                + "issue need issues:create, issues:edit or issues:delete, which the system admin and "
                + "project manager hold."
)
public class IssueControllerWeb {

    private final IssueService issueService;
    private final JsonPartBinder jsonPartBinder;

    public IssueControllerWeb(IssueService issueService,JsonPartBinder jsonPartBinder) {
        this.issueService = issueService;
        this.jsonPartBinder = jsonPartBinder;
    }

    @GetMapping
    @PreAuthorize("@access.can('issues', 'read')")
    @Operation(
            summary = "List all issues",
            description = "Returns the issues one page at a time, paged in the database. With no page size named, a page holds up to 500 rows; read totalPages for the rest. The paginated variant adds filters."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Issues returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read issues")
    })
    public ResponseEntity<PageResponse<IssueDto>> readAllIssues(@Valid PageQueryLookup page) {
        return ResponseEntity.ok(PageResponse.of(issueService.getAllIssuesPaginated(
                page.getPageNo(), page.getPageSize(), null, null, null, null, null, null)));
    }

    @GetMapping("/paginated")
    @PreAuthorize("@access.can('issues', 'read')")
    @Operation(
            summary = "List issues, paginated and filtered",
            description = "Returns a single page of issues, optionally filtered by project, a free-text "
                    + "search on title and description, status, type, the assigned employee, or the "
                    + "employee who created it."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of issues returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read issues")
    })
    public ResponseEntity<PageResponse<IssueDto>> readAllIssuesPaginated(
            @Valid @ParameterObject PageQuery pageQuery,
            @RequestParam(required = false) Long projectId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Long assigneeId,
            @RequestParam(required = false) Long creatorId) {
        Page<IssueDto> issues = issueService.getAllIssuesPaginated(pageQuery.getPageNo(), pageQuery.getPageSize(), projectId, search, status, type, assigneeId, creatorId);
        return new ResponseEntity<>(PageResponse.of(issues), HttpStatus.OK);
    }

    @GetMapping("/stats")
    @PreAuthorize("@access.can('issues', 'read')")
    @Operation(
            summary = "Get issue counts",
            description = "Returns the total matching issue count, a per-status breakdown with every status "
                    + "present, and the open (neither resolved nor closed) and blocked counts, computed in the "
                    + "database over the same project/search/type filters as the paginated listing, so the "
                    + "dashboard stats stay accurate under server-side paging. mine=true counts only the issues "
                    + "assigned to the caller."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Stats returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read issues")
    })
    public ResponseEntity<IssueStatsDto> readIssueStats(
            @RequestParam(required = false) Long projectId,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String type,
            @Parameter(description = "Count only the issues assigned to the caller.")
            @RequestParam(defaultValue = "false") boolean mine) {
        return new ResponseEntity<>(issueService.getIssueStats(projectId, search, type, mine), HttpStatus.OK);
    }

    @GetMapping("/project/{projectId}")
    @PreAuthorize("@access.can('issues', 'read')")
    @Operation(
            summary = "List issues for a project",
            description = "Returns the issues of the given project: the ones linked to it directly and the ones raised on its tasks."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Issues returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read issues"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No project with the given id")
    })
    public ResponseEntity<PageResponse<IssueDto>> readAllIssuesOfProject(@PathVariable Long projectId,
                                                                     @Valid PageQueryLookup page) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(PageResponse.ofList(issueService.getAllIssuesByProjectId(projectId), page));
    }

    @GetMapping("{id}")
    @PreAuthorize("@access.can('issues', 'read')")
    @Operation(
            summary = "Get an issue by id",
            description = "Returns a single issue including its comments and attachments."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Issue found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read issues"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No issue with the given id")
    })
    public ResponseEntity<IssueDto> readAnIssue(@PathVariable Long id) {
        IssueDto issue = issueService.getAnIssue(id);
        return new ResponseEntity<>(issue, HttpStatus.OK);
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('issues', 'create')")
    @Operation(
            summary = "Create an issue",
            description = "Creates an issue from a multipart request. The data part carries the issue "
                    + "details as JSON and the optional attachments part carries supporting files. The "
                    + "task is optional, but the issue must be connected to a project or a domain (a "
                    + "work category); a task supplies its own project. Returns the created issue as a "
                    + "simple view."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "Issue created"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid issue JSON, a field failed validation, the issue names neither a task, a project nor a domain, or it names a project other than its task's"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller lacks the required role in the current tenant, or has no employee record in it, so the record would name nobody")
    })
    public ResponseEntity<IssueSimpleDto> createIssue(
            @Parameter(schema = @Schema(implementation = IssueCreationDto.class))
            @RequestPart("data") String data,
            @RequestParam(value = "attachments",required = false) List<MultipartFile> attachments) throws JsonProcessingException {
        IssueCreationDto dto = jsonPartBinder.read(data, IssueCreationDto.class);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(issueService.addIssue(dto,attachments));
    }

    @PatchMapping(value = "{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('issues', 'edit')")
    @Operation(
            summary = "Partially update an issue",
            description = "Applies field updates from a multipart request. The data part carries the "
                    + "changed fields as JSON and the optional attachments part adds files under the "
                    + "given entityType."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Issue updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid JSON, or a field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to issues"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No issue with the given id")
    })
    public ResponseEntity<IssueSimpleDto> partialUpdateAnIssue(
            @Parameter(schema = @Schema(implementation = IssueUpdateFieldsDto.class))
            @RequestPart(value = "data", required = false) String data,
            @PathVariable Long id,
            @RequestParam(value = "attachments", required = false) List<MultipartFile> attachments,
            @RequestParam(value = "entityType", required = false, defaultValue = "ISSUE_ATTACHMENTS") String entityType) throws JsonProcessingException {
        Map<String, Object> updates = jsonPartBinder.readUpdates(data);
        return ResponseEntity.status(HttpStatus.OK)
                .body(issueService.partialUpdateAnIssue(updates, id, attachments, entityType));
    }

    @GetMapping({"/task-id/{taskId}", "/taskId/{taskId}"})
    @PreAuthorize("@access.can('issues', 'read')")
    @Operation(
            summary = "List issues for a task",
            description = "Returns the issues raised against the given task."
                    + " One page at a time; with no page size named, a page holds up to 500 rows."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Issues returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read issues"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No task with the given id")
    })
    public ResponseEntity<PageResponse<IssueDto>> readAllIssuesForTask(@PathVariable Long taskId,
                                                                   @Valid PageQueryLookup page) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(PageResponse.ofList(issueService.getAllIssuesByTaskId(taskId), page));
    }

    @DeleteMapping("{id}")
    @PreAuthorize("@access.can('issues', 'delete')")
    @Operation(
            summary = "Delete an issue",
            description = "Deletes the issue with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Issue deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to issues"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No issue with the given id")
    })
    public ResponseEntity<ApiResponse> deleteAnIssue(@PathVariable Long id) {
        issueService.deleteAnIssue(id);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Issue with id: " + id + " has been deleted"));
    }

}
