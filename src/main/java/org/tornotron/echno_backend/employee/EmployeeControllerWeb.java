package org.tornotron.echno_backend.employee;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.pagination.UnpagedResultCap;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.employee.dto.EmployeeLookupDto;
import org.tornotron.echno_backend.employee.dto.EmployeeUpdateFieldsDto;
import org.tornotron.echno_backend.employee.dto.OrgRoleAssignmentDto;

import java.util.List;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/employee/web")
@Tag(
        name = "Employees",
        description = "Web-client twin of the employee endpoints. Adds joining an organization as an "
                + "employee, a minimal lookup list for pickers, paginated and filtered listing, manager "
                + "assignment, subordinate and manager lookups, and org-role assignment, alongside the "
                + "same read, update and delete operations as the base employee API."
)
/**
 * Web-client twin of {@link EmployeeController}.
 *
 * <p>There is deliberately no direct create here. An employee is a person's membership of an
 * organization, so the record needs a user to hang off. A person joins by an invitation
 * ({@code POST /api/v1/invitations/web}), and the employee is created when they accept it with the
 * invited address.
 *
 * <p>A commented-out {@code @PostMapping createEmployee} sat here until #675 and is gone. It was
 * never routed, so {@code POST /api/v1/employee/web} answered 401 to an anonymous caller exactly
 * as a real path would, and echno-core published a client method against it on that evidence. A
 * block of commented-out mappings is a suggestion the compiler cannot check and a client reader
 * cannot distinguish from a plan, which is how it misled. If a direct create is wanted, it needs a
 * design that says what it does about the Keycloak user rather than an uncommenting.
 */
public class EmployeeControllerWeb {

    private final EmployeeService employeeService;

    /**
     * Constructs an EmployeeController with the given EmployeeService.
     *
     * @param employeeService The service for handling employee-related business logic.
     */
    public EmployeeControllerWeb(EmployeeService employeeService) {
        this.employeeService = employeeService;
    }

    /**
     * Minimal, non-sensitive employee list for populating pickers. Readable by any
     * tenant member; the full employee reads below are restricted to management roles.
     */
    /** The guard on the picker list, shared with the mobile path in {@link EmployeeController}. */
    static final String LOOKUP_GUARD = "@access.can('team', 'read')";

    @GetMapping("/lookup")
    @PreAuthorize(LOOKUP_GUARD)
    @Operation(
            summary = "List employees for pickers",
            description = "Returns a minimal, non-sensitive list of employees (id and name) for "
                    + "populating selection widgets. Narrow the feed with search, which matches "
                    + "the employee name or the employee id, and size it with limit, which is "
                    + "capped at 500. X-Total-Count carries the true match count and "
                    + "X-Result-Capped is set when rows were left out. Readable by any tenant member."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employees returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records")
    })
    public ResponseEntity<List<EmployeeLookupDto>> lookupEmployees(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "500") int limit) {
        return UnpagedResultCap.respond(employeeService.lookupEmployees(search, limit));
    }

    @GetMapping
    @PreAuthorize("@access.can('team', 'read') and @teamAccess.acrossOrganization('read')")
    @Operation(
            summary = "List all employees",
            description = "Returns at most 500 rows. X-Total-Count carries the true total and X-Result-Capped is set when rows were left out; use the paginated variant for a complete result."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employees returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records")
    })
    public ResponseEntity<List<EmployeeDto>> readAllEmployees() {
        return UnpagedResultCap.respond(employeeService.displayAllEmployees(
                0, UnpagedResultCap.MAX_ROWS, null, null, null));
    }

    @GetMapping("/paginated")
    @PreAuthorize("@access.can('team', 'read') and @teamAccess.acrossOrganization('read')")
    @Operation(
            summary = "List employees, paginated and filtered",
            description = "Returns a single page of employees, optionally filtered by a free-text "
                    + "search on name, employment status, or department."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of employees returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records")
    })
    public ResponseEntity<Page<EmployeeDto>> readAllEmployeesPaginated(
            @Valid @ParameterObject PageQuery pageQuery,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String department) {
        return new ResponseEntity<>(employeeService.displayAllEmployees(pageQuery.getPageNo(), pageQuery.getPageSize(), search, status, department), HttpStatus.OK);
    }

    /**
     * Retrieves a single employee by their ID.
     *
     * <p>The self branch is what makes this read at least as open as the {@code PATCH} beside it,
     * which has always been {@code isSelfOrHasAnyOrgRole}. Without it a person could edit their
     * own record and then be refused reading it back, and any screen that shows the record before
     * offering to edit it failed on the read rather than the write. Same shape as the project
     * reads repaired in {@code eec6c37}. Nothing else widens: a member holding no elevated role
     * still cannot open a colleague's record, which carries salary, date of birth and address.
     * See #710.
     *
     * @param id The ID of the employee to retrieve.
     * @return A {@link ResponseEntity} containing the employee DTO and HTTP status 200 (OK).
     */
    @GetMapping("{id}")
    @PreAuthorize("@access.can('team', 'read') and @teamAccess.allowsFor('read', #id)")
    @Operation(
            summary = "Get an employee by id",
            description = "Returns a single employee's full details. Callable by the employee themselves "
                    + "or by a system admin, HR admin or project manager."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee found"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<EmployeeDto> readAnEmployee(@PathVariable Long id) {
        EmployeeDto employee = employeeService.displayAnEmployee(id);
        return ResponseEntity.status(HttpStatus.OK).body(employee);
    }

    /**
     * Partially updates an existing employee.
     *
     * <p><b>The guard decides the record, not the field.</b> A caller holding neither role reaches
     * this endpoint only through the self clause, and the map they may send is narrowed to what is
     * genuinely theirs by {@link EmployeePatchFieldScope}, which runs in the service and therefore
     * covers this endpoint, its mobile twin and the batch alike. Naming a field outside that set is
     * refused with a 403 rather than dropped. See #735 for why the answer is the field list and
     * not the guard.
     *
     * @param updates A map of fields to update.
     * @param id      The ID of the employee to update.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @PatchMapping("{id}")
    @PreAuthorize("@access.can('team', 'edit') and @teamAccess.allowsFor('edit', #id)")
    @Operation(
            summary = "Partially update an employee",
            description = "Applies the given field updates to the employee with the given id. Callable "
                    + "by the employee themselves or by a system or HR admin. An employee editing "
                    + "their own record may change employeeName, phoneNumber, emailAddress and "
                    + "dateOfBirth; the remaining fields are set by a system admin or an HR admin, "
                    + "and naming one of them without those roles is refused."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "One of the updated fields failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to employee records, or is the employee and named a field only those roles may set"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<ApiResponse> partialUpdateAnEmployee(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                    content = @Content(schema = @Schema(implementation = EmployeeUpdateFieldsDto.class)))
            @RequestBody Map<String, Object> updates,
            @PathVariable Long id) {
        employeeService.partialUpdateAnEmployee(updates,id);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Employee with id: "+id+" updated"));
    }

    /**
     * Deletes an employee by their ID.
     *
     * @param id The ID of the employee to delete.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @DeleteMapping("{id}")
    @PreAuthorize("@access.can('team', 'delete') and @teamAccess.acrossOrganization('delete')")
    @Operation(
            summary = "Delete an employee",
            description = "Deletes the employee record with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<ApiResponse> deleteEmployee(@PathVariable Long id) {
        employeeService.deleteAnEmployee(id);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Employee with id: "+id+" has been deleted"));
    }

    /**
     * Assigns a manager to an employee.
     *
     * @param employeeId The ID of the employee.
     * @param managerId  The ID of the manager to assign.
     * @return A {@link ResponseEntity} containing the updated employee DTO and HTTP status 200 (OK).
     */
    @PutMapping({"/employee-id/{employeeId}/manager-id/{managerId}", "/employeeId/{employeeId}/managerId/{managerId}"})
    @PreAuthorize("@access.can('team', 'edit') and @teamAccess.acrossOrganization('edit')")
    @Operation(
            summary = "Assign a manager",
            description = "Sets the given manager as the reporting manager of the given employee."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Manager assigned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee or manager with the given id")
    })
    public ResponseEntity<EmployeeDto> assignManager(@PathVariable Long employeeId, @PathVariable Long managerId) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.assignManager(employeeId, managerId));
    }

    /**
     * Removes the manager assignment from an employee.
     *
     * @param employeeId The ID of the employee.
     * @return A {@link ResponseEntity} containing the updated employee DTO and HTTP status 200 (OK).
     */
    @DeleteMapping({"/employee-id/{employeeId}/manager", "/employeeId/{employeeId}/manager"})
    @PreAuthorize("@access.can('team', 'edit') and @teamAccess.acrossOrganization('edit')")
    @Operation(
            summary = "Remove a manager assignment",
            description = "Clears the reporting manager on the given employee."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Manager removed"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<EmployeeDto> removeManager(@PathVariable Long employeeId) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.removeManager(employeeId));
    }

    /**
     * Retrieves all direct subordinates of a manager.
     *
     * @param managerId The ID of the manager.
     * @return A {@link ResponseEntity} containing a list of employee DTOs who report to the manager and HTTP status 200 (OK).
     */
    @GetMapping({"/manager-id/{managerId}/subordinates", "/managerId/{managerId}/subordinates"})
    @PreAuthorize("@access.can('team', 'read-reporting-lines') and @teamAccess.allowsFor('read-reporting-lines', #managerId)")
    @Operation(
            summary = "List a manager's direct subordinates",
            description = "Returns every employee who reports directly to the given manager. Callable "
                    + "by that manager, or by a system or HR admin for anybody."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Subordinates returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No manager with the given id")
    })
    public ResponseEntity<List<EmployeeDto>> getDirectSubordinates(@PathVariable Long managerId) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.getDirectSubordinates(managerId));
    }

    @GetMapping("/managers")
    @PreAuthorize("@access.can('team', 'read') and @teamAccess.acrossOrganization('read')")
    @Operation(
            summary = "List all managers",
            description = "Returns every employee holding a manager organization role in the current tenant."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Managers returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records")
    })
    public ResponseEntity<List<EmployeeDto>> getAllTheManagers() {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.readAllTheManagers());
    }

    @GetMapping("/managers/organization-id/{organizationId}")
    @PreAuthorize("@orgSecurity.isCurrentTenant(#organizationId) and @access.can('team', 'read') and @teamAccess.acrossOrganization('read')")
    @Operation(
            summary = "List managers for an organization",
            description = "Returns every employee holding a manager organization role within the given "
                    + "organization, which has to be the caller's own. Identical to the list beside it, "
                    + "which takes the organization from the session instead."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Managers returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller named an organization that is not the current tenant, or may not read employee records across it"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No organization with the given id")
    })
    public ResponseEntity<List<EmployeeDto>> getAllManagersForAnOrganization(@PathVariable Long organizationId) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.readAllTheManagersByOrganizationId(organizationId));
    }

    @PostMapping("/{employeeId}/roles")
    @PreAuthorize("@access.can('team', 'edit') and @teamAccess.acrossOrganization('edit')")
    @Operation(
            summary = "Assign an org role",
            description = "Grants the given organization role to the employee."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Role assigned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "A field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<EmployeeDto> assignOrgRole(@PathVariable Long employeeId, @Valid @RequestBody OrgRoleAssignmentDto dto) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.assignOrgRole(employeeId, dto.getRole()));
    }

    @DeleteMapping("/{employeeId}/roles/{role}")
    @PreAuthorize("@access.can('team', 'edit') and @teamAccess.acrossOrganization('edit')")
    @Operation(
            summary = "Remove an org role",
            description = "Revokes the given organization role from the employee."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Role removed"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<EmployeeDto> removeOrgRole(@PathVariable Long employeeId, @PathVariable OrgRole role) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.removeOrgRole(employeeId, role));
    }

    /**
     * The roles one colleague holds, readable by any member of the organization.
     *
     * <p>Membership is deliberate rather than left over. Knowing who the site manager or the HR
     * admin is, is how a person finds who to route a request to, and a directory that hides it is
     * worse than one that shows it. The answer crosses no tenant, since {@code Employee} carries
     * the org filter, and grants nothing: reading a role is not holding it. What it does give away
     * is the shape of the organization's permissions to anyone who walks employee ids, which is
     * reconnaissance rather than access, and the ids are already enumerable through the lookup
     * list. #710 raised it and it was closed as a decision on that reasoning. The residual
     * question, whether the full role set per person is the right granularity or whether a
     * "contactable roles" view would serve the directory better, is a product one and is not
     * answered by narrowing this to an admin role.
     */
    @GetMapping("/{employeeId}/roles")
    @PreAuthorize("@access.can('team', 'read')")
    @Operation(
            summary = "Get an employee's org roles",
            description = "Returns the set of organization roles held by the given employee. Open to any "
                    + "member of the organization, since knowing who holds which role is how work is "
                    + "routed."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Roles returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read employee records"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No employee with the given id")
    })
    public ResponseEntity<Set<OrgRole>> getOrgRoles(@PathVariable Long employeeId) {
        return ResponseEntity.status(HttpStatus.OK).body(employeeService.getOrgRoles(employeeId));
    }

}
