package org.tornotron.echno_backend.user;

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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.response.ApiResponse;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.organization.dto.OrganizationDto;
import org.tornotron.echno_backend.user.dto.UserDto;
import org.tornotron.echno_backend.user.dto.UserPatchDto;

import java.util.List;
import java.util.Map;
import org.tornotron.echno_backend.user.dto.UserUpdateFieldsDto;

@RestController
@RequestMapping("/api/v1/user/web")
@Validated
@Tag(
        name = "Users",
        description = "Web-client twin of the user endpoints. Adds the current-user shortcut, the "
                + "employee memberships of the caller, and a multipart profile-update path for the "
                + "profile picture and CV, alongside the same listing, batch update and delete "
                + "operations as the base user API."
)
public class UserControllerWeb {

    private final UserService userService;
    private final JsonPartBinder jsonPartBinder;
    private final UserContextService userContextService;
    private final CurrentUserService currentUser;

    /**
     * Constructs a UserController with the given UserService.
     *
     * @param userService The service for handling user-related business logic.
     * @param jsonPartBinder Reads and validates the JSON part of a multipart request.
     */
    public UserControllerWeb(UserService userService, JsonPartBinder jsonPartBinder, UserContextService userContextService,
                             CurrentUserService currentUser) {
        this.userService = userService;
        this.jsonPartBinder = jsonPartBinder;
        this.userContextService = userContextService;
        this.currentUser = currentUser;
    }

    /**
     * Retrieves a paginated list of all users.
     *
     * @param pageQuery Page index and page size, bounded by {@link PageQuery}.
     * @return A {@link ResponseEntity} containing the list of user DTOs and HTTP status 200 (OK).
     */
    @PreAuthorize("@access.can('team', 'read-user-accounts') and @teamAccess.acrossOrganization('read-user-accounts')")
    @GetMapping("/all")
    @Operation(
            summary = "List users",
            description = "Returns a single page of user accounts. The pageNo and pageSize parameters "
                    + "control paging; only the page content is returned, without paging metadata."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Page of users returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not read user accounts")
    })
    public ResponseEntity<List<UserDto>> readAllUsers(@Valid @ParameterObject PageQuery pageQuery) {
        Page<UserDto> users = userService.getAllUsers(pageQuery.getPageNo(),pageQuery.getPageSize());
        return new ResponseEntity<>(users.getContent(), HttpStatus.OK);
    }

    /**
     * Retrieves all organizations associated with a specific user.
     *
     * @param userId The ID of the user.
     * @return A {@link ResponseEntity} containing a list of organization DTOs and HTTP status 200 (OK).
     */
    @PreAuthorize("@orgSecurity.isSelfUser(#userId) or (@access.can('team', 'manage-user-accounts') and @teamAccess.acrossOrganization('manage-user-accounts'))")
    @GetMapping("/{userId}/organizations")
    @Operation(
            summary = "List a user's organizations",
            description = "Returns every organization the given user belongs to. Callable by the user "
                    + "themselves or by a system admin."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Organizations returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller is not the user and may not manage user accounts"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No user with the given id")
    })
    public ResponseEntity<List<OrganizationDto>> readAllOrganizationsForCurrentUser(@PathVariable Long userId) {
        // Callers asking for their own list get every organization they belong to; the list is
        // what they choose an organization from. Anyone else sees only the current tenant's.
        List<OrganizationDto> organizations = userId.equals(userContextService.getCurrentUserId())
                ? userService.getOwnOrganizations(userId)
                : userService.getOrganizationsForCurrentUser(userId);
        return ResponseEntity.status(HttpStatus.OK).body(organizations);
    }

    /**
     * One page of the organizations associated with a specific user. The bare-array route above
     * stays for the released apps that read it.
     *
     * @param userId    The ID of the user.
     * @param pageQuery Page index and page size, bounded by {@link PageQuery}.
     * @return A {@link ResponseEntity} containing one page of organization DTOs and HTTP status 200 (OK).
     */
    @PreAuthorize("@orgSecurity.isSelfUser(#userId) or (@access.can('team', 'manage-user-accounts') and @teamAccess.acrossOrganization('manage-user-accounts'))")
    @GetMapping("/{userId}/organizations/paginated")
    @Operation(
            summary = "List a user's organizations, one page at a time",
            description = "Returns one page of the organizations the given user belongs to, ordered by "
                    + "organization id, in the paged list envelope. The rows are the same as those of "
                    + "GET /api/v1/user/web/{userId}/organizations. Callable by the user themselves or by a "
                    + "system admin. The user themselves sees every organization they belong to and, like "
                    + "the unpaged list, needs no X-Organization-Id; only the organization the request is "
                    + "scoped to carries its employees and projects. Anyone else sees only the current "
                    + "organization."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "One page of organizations returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The page index or page size is out of range"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller is not the user and may not manage user accounts")
    })
    public ResponseEntity<PageResponse<OrganizationDto>> readOrganizationsPageForUser(
            @PathVariable Long userId, @Valid @ParameterObject PageQuery pageQuery) {
        Pageable pageable = PageRequest.of(pageQuery.getPageNo(), pageQuery.getPageSize());
        Page<OrganizationDto> organizations = userId.equals(userContextService.getCurrentUserId())
                ? userService.getOwnOrganizations(userId, pageable)
                : userService.getOrganizationsForCurrentUser(userId, pageable);
        return ResponseEntity.ok(PageResponse.of(organizations));
    }

    /**
     * Retrieves a single user by their ID.
     *
     * @return A {@link ResponseEntity} containing the user DTO and HTTP status 200 (OK).
     */
//    @GetMapping
//    public ResponseEntity<UserDto> readAnUser(JwtAuthenticationToken authenticationToken) {
//        return ResponseEntity.status(HttpStatus.OK).body(userService.getAnUser(authenticationToken.getToken().getClaimAsString("sub")));
//    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping
    @Operation(
            summary = "Get the current user",
            description = "Resolves the caller's user record from their identity provider account. This is the "
                    + "first call an app makes after sign-in, and it is where an accepted invitation becomes an "
                    + "employee: the account is linked only when the provider says this account accepted it and "
                    + "its verified address is exactly the invited one."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "User returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Caller is not authenticated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No user matches the caller's account, and no invitation it accepted could be linked")
    })
    public ResponseEntity<UserDto> getCurrentUser() {
        return ResponseEntity.ok(currentUser.currentUser());
    }

    @PreAuthorize("isAuthenticated()")
    @GetMapping("/employees")
    @Operation(
            summary = "List the current user's employee records",
            description = "Returns every employee record linked to the caller's user account, across "
                    + "the organizations they belong to."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Employee records returned"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "Caller is not authenticated")
    })
    public ResponseEntity<List<EmployeeDto>> getEmployeesForCurrentUser() {
        List<EmployeeDto> employees = userService.getEmployeesForUser(userContextService.getCurrentUserId());
        return ResponseEntity.ok(employees);
    }

    /**
     * Partially updates an existing user. A user may update their own record; org admins may update any.
     *
     * @param data    JSON string containing the fields to update.
     * @param id      The ID of the user to update.
     * @param profilePicture Optional profile picture file.
     * @param cv      Optional CV/resume file.
     * @return A {@link ResponseEntity} with the updated user's DTO and HTTP status 200 (OK).
     */
    @PreAuthorize("@orgSecurity.isSelfUser(#id) or (@access.can('team', 'manage-user-accounts') and @teamAccess.acrossOrganization('manage-user-accounts'))")
    @PatchMapping(value = "{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(
            summary = "Partially update a user",
            description = "Applies field updates from a multipart request. The data part carries the "
                    + "changed fields as JSON, and the optional profilePicture and cv parts replace those "
                    + "files. Callable by the user themselves or by a system admin."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "User updated"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "The data part is not valid JSON, or a field failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller is not the user and may not manage user accounts"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No user with the given id in this organization"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The email address or phone number is already in use, or the user also belongs to another organization and the change names a field only they may change")
    })
    public ResponseEntity<UserDto> partialUpdateAUser(
            @Parameter(schema = @Schema(implementation = UserUpdateFieldsDto.class))
            @RequestPart(value = "data", required = false) String data,
            @PathVariable Long id,
            @RequestParam(value = "profilePicture", required = false) MultipartFile profilePicture,
            @RequestParam(value = "cv", required = false) MultipartFile cv) throws JsonProcessingException {
        Map<String, Object> updates = jsonPartBinder.readUpdates(data);
        return ResponseEntity.status(HttpStatus.OK).body(userService.partialUpdateAnUser(updates, id, profilePicture, cv));
    }
    /**
     * Updates multiple users in a batch.
     *
     * @param updates A list of DTOs containing the updates for each user.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @PreAuthorize("@access.can('team', 'manage-user-accounts') and @teamAccess.acrossOrganization('manage-user-accounts')")
    @PatchMapping("/batch")
    @Operation(
            summary = "Batch update users",
            description = "Applies partial updates to several users in one call. Each entry names a user "
                    + "id and the map of fields to change on that user."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "Batch update applied"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "One of the update entries failed validation"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to user accounts"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "An email address or phone number is already in use, or a user also belongs to another organization and the entry names a field only they may change")
    })
    public ResponseEntity<ApiResponse> batchUpdateUsers(@Valid @RequestBody List<UserPatchDto> updates) {
        userService.batchUpdateUser(updates);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("Batch update successful"));
    }

    /**
     * Deletes a user by their ID.
     *
     * @param id The ID of the user to delete.
     * @return A {@link ResponseEntity} with a success message and HTTP status 200 (OK).
     */
    @PreAuthorize("@access.can('team', 'manage-user-accounts') and @teamAccess.acrossOrganization('manage-user-accounts')")
    @DeleteMapping("{id}")
    @Operation(
            summary = "Delete a user",
            description = "Deletes the user account with the given id."
    )
    @ApiResponses({
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "User deleted"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "Caller may not make this change to user accounts"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "No user with the given id in this organization"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "The user also belongs to another organization, so the account is not deleted")
    })
    public ResponseEntity<ApiResponse> deleteAnUser(@PathVariable Long id) {
        userService.deleteAnUser(id);
        return ResponseEntity.status(HttpStatus.OK).body(new ApiResponse("User with ID " + id + " deleted successfully"));
    }

}
