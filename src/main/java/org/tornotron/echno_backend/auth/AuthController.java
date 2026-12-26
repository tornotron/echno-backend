package org.tornotron.echno_backend.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.user.UserService;
import org.tornotron.echno_backend.user.dto.UserDto;
import org.tornotron.echno_backend.user.dto.UserRegistrationDto;

@RestController
@RequestMapping("/api/v1/auth")
@Tag(
        name = "Auth",
        description = "Unauthenticated entry point for creating a new account. Registration provisions "
                + "the Keycloak identity behind a user and the corresponding user record in one call."
)
public class AuthController {

    private final UserService userService;
    private final IdentityProvider identityProvider;

    public AuthController(UserService userService, IdentityProvider identityProvider) {
        this.userService = userService;
        this.identityProvider = identityProvider;
    }

    @PostMapping("/register")
    @PreAuthorize("permitAll()")
    @SecurityRequirements
    @Operation(
            summary = "Register a new user",
            description = "Creates a Keycloak identity and a user record from the given registration "
                    + "details. Open to unauthenticated callers. Answers only where the identity provider "
                    + "takes self-registration; elsewhere people arrive by invitation and this is 404."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "User registered"),
            @ApiResponse(responseCode = "404", description = "This stack's identity provider takes no self-registration"),
            @ApiResponse(responseCode = "400", description = "A field failed validation, including "
                    + "acceptTerms not being true. errors names each field that failed."),
            @ApiResponse(responseCode = "409", description = "The username or the email is already "
                    + "taken. errors names the field: errors.userName or errors.email.",
                    content = @Content(
                            schema = @Schema(implementation = ProblemDetail.class),
                            examples = {
                                    @ExampleObject(name = "userName", value = """
                                            {"title": "Duplicate Resource", "status": 409,
                                             "detail": "The username 'site.engineer' is already taken. Please choose a different username.",
                                             "errors": {"userName": "The username 'site.engineer' is already taken. Please choose a different username."}}"""),
                                    @ExampleObject(name = "email", value = """
                                            {"title": "Duplicate Resource", "status": 409,
                                             "detail": "An account with this email already exists. Please sign in, or register with a different email.",
                                             "errors": {"email": "An account with this email already exists. Please sign in, or register with a different email."}}""")
                            }))
    })
    public ResponseEntity<UserDto> registerUser(@Valid @RequestBody UserRegistrationDto userRegistrationDto) {
        if (identityProvider.capabilities().selfRegistration().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        UserDto createdUser = userService.registerUser(userRegistrationDto);
        return new ResponseEntity<>(createdUser, HttpStatus.CREATED);
    }
}
