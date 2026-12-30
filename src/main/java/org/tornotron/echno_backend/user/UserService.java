package org.tornotron.echno_backend.user;

import org.tornotron.echno_backend.common.service.ReaderView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.multitenancy.BypassTenantFilter;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.payload.PartialUpdateKeys;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.employee.mapper.EmployeeMapper;
import org.tornotron.echno_backend.user.mapper.UserMapper;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.identity.ExternalUserId;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.SelfRegistration;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.organization.Organization;
import org.tornotron.echno_backend.organization.dto.OrganizationDto;
import org.tornotron.echno_backend.user.dto.UserDto;
import org.tornotron.echno_backend.user.dto.UserPatchDto;
import org.tornotron.echno_backend.user.dto.UserRegistrationDto;
import org.tornotron.echno_backend.user.enums.UserRole;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Service class for managing users.
 * Handles business logic related to user creation, retrieval, updates, and deletion.
 */
@Service
public class UserService {

    private static final Logger logger = LoggerFactory.getLogger(UserService.class);
    private static final String USERS_FOLDER = "users";
    private static final String ATTACHMENT_TYPE_PROFILE_PICTURE = "USER_PROFILE_PICTURE";
    private static final String ATTACHMENT_TYPE_CV = "USER_CV";

    private final UserRepository userRepository;
    private final IdentityProvider identityProvider;
    private final IdentityLinks identityLinks;
    private final AttachmentService attachmentService;
    private final FileStorageService fileStorageService;
    private final EmployeeMapper employeeMapper;
    private final UserMapper userMapper;
    private final org.tornotron.echno_backend.organization.mapper.OrganizationMapper organizationMapper;
    private final UserContextService userContext;
    private final ReaderView readerView;

    /**
     * What a person signs in with. Nobody changes these through a profile update: the sign-in email
     * changes only by a request a System Admin approves ({@code EmailChangeService}), which also
     * changes it at the identity provider so sign-in keeps working.
     */
    static final Set<String> SIGN_IN_FIELDS = Set.of("email");

    /**
     * Constructs a UserService with the given UserRepository.
     *
     * @param userRepository The repository for user data access.
     * @param identityProvider The identity provider accounts are created at.
     * @param identityLinks    Records which account a new user is.
     * @param attachmentService The service for attachment operations.
     */
    public UserService(UserRepository userRepository, IdentityProvider identityProvider, IdentityLinks identityLinks, AttachmentService attachmentService,FileStorageService fileStorageService, EmployeeMapper employeeMapper, UserMapper userMapper, org.tornotron.echno_backend.organization.mapper.OrganizationMapper organizationMapper, UserContextService userContext, ReaderView readerView) {
        this.userRepository = userRepository;
        this.identityProvider = identityProvider;
        this.identityLinks = identityLinks;
        this.attachmentService = attachmentService;
        this.fileStorageService = fileStorageService;
        this.employeeMapper = employeeMapper;
        this.userMapper = userMapper;
        this.organizationMapper = organizationMapper;
        this.userContext = userContext;
        this.readerView = readerView;
    }

    /**
     * Registers a new user.
     *
     * @param userRegistrationDto DTO containing the details for the new user.
     * @return The DTO of the newly created user.
     */
    @Transactional
    public UserDto registerUser(UserRegistrationDto userRegistrationDto) {
        if (userRepository.existsUserByEmail(userRegistrationDto.email())) {
            throw new DuplicateResourceException(
                    "An account with this email already exists. Please sign in, or register with a different email.",
                    "email");
        }

        SelfRegistration registration = identityProvider.capabilities().selfRegistration()
                .orElseThrow(() -> new InvalidRequestException("Accounts here come from an invitation, not from registering"));

        ExternalUserId account = registration.createAccount(userRegistrationDto.userName(), userRegistrationDto.email(), userRegistrationDto.password());

        try {
            User user = new User();
            user.setName(userRegistrationDto.name());
            user.setPhone(userRegistrationDto.phone());
            user.setGender(userRegistrationDto.gender());
            user.setDateOfBirth(userRegistrationDto.dateOfBirth());
            user.setEmail(userRegistrationDto.email());
            user.setRole(registrationRole(userRegistrationDto.role()));
            User saved = userRepository.save(user);
            identityLinks.linkUser(account, saved.getId());
            return userMapper.toDto(saved);
        } catch (Exception e) {
            registration.deleteAccount(account);
            throw e;
        }
    }

    /**
     * The legacy role a self-registered user is stored with. Someone who signs up goes on to create
     * their own organization, so a sign-up that names no role is an {@link UserRole#OWNER}. A role
     * that is named must be one of {@link UserRole}'s values. Access is decided by organization
     * roles, not by this field.
     */
    static UserRole registrationRole(String role) {
        if (role == null || role.isBlank()) {
            return UserRole.OWNER;
        }
        try {
            return UserRole.valueOf(role.trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("'" + role + "' is not a valid user role");
        }
    }

    /**
     * Retrieves the organizations a user belongs to, as seen from the caller's current tenant.
     *
     * <p>The query runs under the {@code orgFilter}, so someone managing another person's account
     * sees only that person's membership in their own organization, never the others. The caller's
     * own list goes through {@link #getOwnOrganizations(Long)} instead.
     *
     * @param userId The ID of the user.
     * @return A list of organization DTOs.
     */
    @Transactional(readOnly = true)
    public List<OrganizationDto> getOrganizationsForCurrentUser(Long userId) {
        Long callerId = userContext.getCurrentUserId();
        return userRepository.findOrganizationsByUserId(userId)
                .stream()
                .map(org -> asReadBy(org, callerId))
                .collect(Collectors.toList());

    }

    /**
     * Retrieves every organization the caller belongs to.
     *
     * <p>This is the list a person picks their organization from, so it has to answer across all of
     * them whichever one the request is scoped to, or with none chosen yet. Under a tenant the
     * {@code orgFilter} would narrow the employment rows it reads to that one organization. The
     * bypass is safe because the controller calls this only when {@code callerId} is the caller's
     * own user id, so every row it reads is one of the caller's own memberships. Only the organization
     * the request is scoped to comes back with its employees and projects, as before.
     *
     * @param callerId The caller's own Echno user id.
     * @return A list of organization DTOs, one per organization the caller is employed by.
     */
    @BypassTenantFilter
    @Transactional(readOnly = true)
    public List<OrganizationDto> getOwnOrganizations(Long callerId) {
        if (callerId == null) {
            return List.of();
        }
        // The organization the request is scoped to keeps the full DTO it always had. The others
        // leave out their rosters and project trees: the caller is choosing between them here, and
        // reading another organization's people from this one is not what the bypass is for.
        Long currentOrgId = TenantContext.getCurrentOrgId();
        return userRepository.findOrganizationsByUserId(callerId)
                .stream()
                .map(org -> toOwnMembershipDto(org, currentOrgId))
                .toList();
    }

    /**
     * One page of {@link #getOrganizationsForCurrentUser(Long)}, under the same tenant filter.
     *
     * @param userId   The ID of the user.
     * @param pageable The page to read.
     * @return A page of organization DTOs.
     */
    @Transactional(readOnly = true)
    public Page<OrganizationDto> getOrganizationsForCurrentUser(Long userId, Pageable pageable) {
        Long callerId = userContext.getCurrentUserId();
        return userRepository.findOrganizationsByUserId(userId, pageable)
                .map(org -> asReadBy(org, callerId));
    }

    /**
     * One page of {@link #getOwnOrganizations(Long)}. The bypass is safe on the same condition:
     * {@code callerId} is the caller's own user id.
     *
     * @param callerId The caller's own Echno user id.
     * @param pageable The page to read.
     * @return A page of organization DTOs, one per organization the caller is employed by.
     */
    @BypassTenantFilter
    @Transactional(readOnly = true)
    public Page<OrganizationDto> getOwnOrganizations(Long callerId, Pageable pageable) {
        if (callerId == null) {
            return Page.empty(pageable);
        }
        Long currentOrgId = TenantContext.getCurrentOrgId();
        return userRepository.findOrganizationsByUserId(callerId, pageable)
                .map(org -> toOwnMembershipDto(org, currentOrgId));
    }

    private OrganizationDto toOwnMembershipDto(Organization org, Long currentOrgId) {
        return org.getId().equals(currentOrgId)
                ? asReadBy(org, userContext.getCurrentUserId())
                : organizationMapper.toMembershipDto(org);
    }

    /**
     * An organization as the caller may read it: with its roster and project tree only for a caller
     * who reads its staff directory, and without them for anyone else, such as a client or owner.
     */
    private OrganizationDto asReadBy(Organization org, Long callerId) {
        return readerView.readsDirectoryOf(org, callerId)
                ? organizationMapper.toDto(org)
                : organizationMapper.toMembershipDto(org);
    }

    /**
     * Retrieves every employee record of a user, across all the organizations they belong to.
     *
     * <p>The web app reads the caller's roles from this list, picking the record of the organization
     * it is working in. The records are fetched through the user, so under a tenant the load
     * listener used to refuse the record from the caller's other organization and the whole request
     * failed: a member of two organizations then had no roles in either (ClickUp 14zdkkvzh16). The
     * bypass is safe because the only caller passes the caller's own user id, so every record read
     * here is the caller's own.
     *
     * @param userId The Echno id of the user, or null when the caller has none yet.
     * @return A list of employee DTOs.
     */
    @BypassTenantFilter
    @Transactional(readOnly = true)
    public List<EmployeeDto> getEmployeesForUser(Long userId) {
        if (userId == null) {
            return List.of();
        }
        return userRepository.findUserWithEmployeesById(userId)
                .map(user -> user.getEmployees().stream()
                        .map(emp -> employeeMapper.toDto(emp))
                        .collect(Collectors.toList()))
                .orElse(List.of());
    }

    /**
     * Retrieves the current user with attachments eagerly loaded.
     *
     * @param userId The Echno id of the user, or null when the caller has none yet.
     * @return The user DTO.
     * @throws ResourceNotFoundException if the caller has no user.
     */
    @Transactional(readOnly = true)
    public UserDto getCurrentUserDto(Long userId) {
        if (userId == null) {
            throw new ResourceNotFoundException("The signed-in account has no user yet");
        }
        return userRepository.findUserWithAttachmentsById(userId)
                .map(user -> userMapper.toDto(user))
                .orElseThrow(() -> new ResourceNotFoundException("User " + userId + " was not found"));
    }

    /**
     * Retrieves a paginated list of all users.
     *
     * @param pageNo   The page number to retrieve.
     * @param pageSize The number of users per page.
     * @return A {@link Page} of user DTOs.
     */
    @Transactional(readOnly = true)
    public Page<UserDto> getAllUsers(int pageNo, int pageSize) {
        // Scope the directory to the caller's tenant. User is not a tenant-scoped
        // entity, so the Hibernate org filter does not apply here; without this a
        // findAll returns every tenant's users. Fail closed if there is no org
        // context (the controller guard should already prevent that).
        Long organizationId = TenantContext.getCurrentOrgId();
        if (organizationId == null) {
            throw new AccessDeniedException("No organization context; cannot list users.");
        }
        Pageable pageable = PageRequest.of(pageNo,pageSize, Sort.by(Sort.Direction.ASC,"id"));
        return userRepository.findUsersByOrganizationId(organizationId, pageable)
                .map(usr -> userMapper.toDto(usr));
    }

    /**
     * Partially updates an existing user (without file uploads).
     *
     * @param updates A map of fields to update.
     * @param id      The ID of the user to update.
     * @return The DTO of the updated user.
     * @throws ResourceNotFoundException if no user with the given ID is found.
     */
    @Transactional
    public UserDto partialUpdateAnUser(Map<String, Object> updates, Long id) {
        return partialUpdateAnUser(updates, id, null, null);
    }

    /**
     * Partially updates an existing user with optional file uploads.
     *
     * @param updates A map of fields to update.
     * @param id      The ID of the user to update.
     * @param profilePicture Optional profile picture file.
     * @param cv Optional CV/resume file.
     * @return The DTO of the updated user.
     * @throws ResourceNotFoundException if no user with the given ID is found.
     */
    @Transactional
    public UserDto partialUpdateAnUser(Map<String, Object> updates, Long id, MultipartFile profilePicture, MultipartFile cv) {
        refuseSignInChanges(updates.keySet());
        User user;
        if (id != null && id.equals(userContext.getCurrentUserId())) {
            user = userRepository.findById(id)
                    .orElseThrow(() -> new ResourceNotFoundException("User with ID " + id + " was not found"));
        } else {
            user = requireInCurrentOrganization(id);
        }
        applyUpdates(updates, user);

        handleProfilePictureUpload(user, profilePicture, id);
        handleCvUpload(user, cv, id);

        return userMapper.toDto(userRepository.save(user));
    }

    private void applyUpdates(Map<String, Object> updates, User user) {
        updates.forEach((key, value) -> {
            switch (key) {
                case "name" -> user.setName((String) value);
                case "defaultOrganizationId" -> user.setDefaultOrganizationId(parseDefaultOrganizationId(value));
                case "gender" -> user.setGender((String) value);
                case "bloodGroup" -> user.setBloodGroup((String) value);
                case "phone" -> user.setPhone((String) value);
                case "dateOfBirth" -> user.setDateOfBirth(parseDateOfBirth(value));
                case "qualification" -> user.setQualification((String) value);
                case "address" -> user.setAddress((String) value);
                case "experience" -> user.setExperience(parseExperience(value));
                case "cvUrl" -> user.setCvUrl((String) value);
                case "emergencyContact" -> user.setEmergencyContact((String) value);
                case "role" -> user.setRole(value != null ? UserRole.valueOf((String) value) : null);
                case "profilePictureUrl" -> user.setProfilePictureUrl((String) value);
                case "skills" -> user.setSkills(parseSkills(value));
                case "certifications" -> user.setCertifications(parseCertifications(value));
                // Nothing is dropped on purpose here: echno-core sends this endpoint no key it
                // does not declare. The branch used to be an empty block, which is the same silent
                // drop written down. See echno-core#57.
                default -> PartialUpdateKeys.reportUnknown(logger, "user", user.getId(), key);
            }
        });
    }

    /**
     * Years of experience as a whole number. Jackson gives 4 as Integer and 4.0 as Double, so
     * both are read through {@link Number}; a fraction or a value past the int range is refused
     * rather than truncated.
     */
    private Integer parseExperience(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            double asDouble = number.doubleValue();
            if (asDouble == Math.rint(asDouble) && asDouble >= Integer.MIN_VALUE && asDouble <= Integer.MAX_VALUE) {
                return number.intValue();
            }
        }
        throw new IllegalArgumentException("experience must be a whole number of years");
    }

    private Long parseDefaultOrganizationId(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        throw new IllegalArgumentException("defaultOrganizationId must be a number");
    }

    private LocalDateTime parseDateOfBirth(Object value) {
        if (value instanceof String) {
            return LocalDateTime.parse((String) value);
        }
        if (value instanceof LocalDateTime) {
            return (LocalDateTime) value;
        }
        return null;
    }

    private List<String> parseSkills(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> rawList)) {
            throw new IllegalArgumentException("Skills must be a list");
        }
        return rawList.stream()
                .map(this::validateSkill)
                .toList();
    }

    private String validateSkill(Object item) {
        if (item == null) {
            throw new IllegalArgumentException("Skill cannot be null");
        }
        if (!(item instanceof String)) {
            throw new IllegalArgumentException("Each skill must be a string");
        }
        String skill = ((String) item).trim();
        if (skill.isBlank()) {
            throw new IllegalArgumentException("Skill cannot be blank");
        }
        if (skill.length() > 100) {
            throw new IllegalArgumentException("Skill cannot exceed 100 characters");
        }
        return skill;
    }

    private List<String> parseCertifications(Object value) {
        if (value == null) {
            return null;
        }
        if (!(value instanceof List<?> rawList)) {
            throw new IllegalArgumentException("Certification must be a list");
        }
        return rawList.stream()
                .map(this::validateCertification)
                .toList();
    }

    private String validateCertification(Object item) {
        if (item == null) {
            throw new IllegalArgumentException("Certification cannot be null");
        }
        if (!(item instanceof String)) {
            throw new IllegalArgumentException("Each certification must be a string");
        }
        String certification = ((String) item).trim();
        if (certification.isBlank()) {
            throw new IllegalArgumentException("Certification cannot be blank");
        }
        if (certification.length() > 100) {
            throw new IllegalArgumentException("Certification cannot exceed 100 characters");
        }
        return certification;
    }

    private void handleProfilePictureUpload(User user, MultipartFile profilePicture, Long userId) {
        if (profilePicture != null && !profilePicture.isEmpty()) {
            Attachment attachment = attachmentService.uploadAttachment(
                    profilePicture, ATTACHMENT_TYPE_PROFILE_PICTURE, userId, USERS_FOLDER);
            user.setProfilePictureUrl(attachment.getUrl());
            user.addAttachment(attachment);
        }
    }

    private void handleCvUpload(User user, MultipartFile cv, Long userId) {
        if (cv != null && !cv.isEmpty()) {
            Attachment attachment = attachmentService.uploadAttachment(
                    cv, ATTACHMENT_TYPE_CV, userId, USERS_FOLDER);
            user.setCvUrl(attachment.getUrl());
            user.addAttachment(attachment);
        }
    }

    /**
     * Updates multiple users in a batch.
     *
     * @param updates A list of DTOs containing the updates for each user.
     */
    @Transactional
    public void batchUpdateUser(List<UserPatchDto> updates) {
        Long organizationId = TenantContext.getCurrentOrgId();
        if (organizationId == null) {
            throw new AccessDeniedException("No organization context; cannot batch update users");
        }

        List<Long> userIds = updates.stream().map(UserPatchDto::id).collect(Collectors.toList());
        // Scope the load to the caller's organization (findAllById would load users
        // from any tenant by primary key, which the org filter never covers).
        List<User> users = userRepository.findUsersByOrganizationIdAndIdIn(organizationId, userIds);

        Set<Long> foundIds = users.stream().map(User::getId).collect(Collectors.toSet());
        List<Long> outsideOrg = userIds.stream().filter(id -> !foundIds.contains(id)).collect(Collectors.toList());
        if (!outsideOrg.isEmpty()) {
            throw new AccessDeniedException("Cannot update users outside your organization: " + outsideOrg);
        }

        Map<Long, User> userMap = users.stream().collect(Collectors.toMap(User::getId, user -> user));
        for (UserPatchDto update : updates) {
            if (update.updates() != null) {
                refuseSignInChanges(update.updates().keySet());
            }
        }

        updates.forEach(update -> {
            User user = userMap.get(update.id());
            if (user != null) {
                applyUpdates(update.updates(), user);
            }
        });

        userRepository.saveAll(users);
    }

    /**
     * Deletes a user by their ID.
     *
     * @param id The ID of the user to delete.
     * @throws ResourceNotFoundException if no user with the given ID is found.
     */
    @Transactional
    public void deleteAnUser(Long id) {
        User user = requireInCurrentOrganization(id);
        if (userRepository.countOrganizationsOfUser(user.getId()) > 1) {
            throw new SharedUserException("User with ID " + id + " also belongs to another organization, "
                    + "so the account is not deleted; remove their employee record from this organization instead");
        }
        userRepository.deleteById(user.getId());
    }

    /**
     * The user, if they are employed in the caller's organization. {@link User} is not tenant scoped,
     * so a plain load by id would reach every organization's users; one outside the caller's is
     * reported missing, as a record in another organization is everywhere else.
     */
    private User requireInCurrentOrganization(Long id) {
        Long organizationId = TenantContext.getCurrentOrgId();
        if (organizationId == null || id == null) {
            throw new ResourceNotFoundException("User with ID " + id + " was not found");
        }
        return userRepository.findUsersByOrganizationIdAndIdIn(organizationId, List.of(id)).stream()
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("User with ID " + id + " was not found"));
    }

    /**
     * Refuses a change to what a person signs in with, whoever asks. The person requests a new address
     * and a System Admin approves it (ClickUp 14zdkkvx4gf).
     */
    private static void refuseSignInChanges(Set<String> fields) {
        List<String> signIn = fields.stream().filter(SIGN_IN_FIELDS::contains).sorted().toList();
        if (!signIn.isEmpty()) {
            throw new InvalidRequestException("The sign-in email is not changed by a profile update. Ask for the "
                    + "change from your profile and a System Admin approves it.");
        }
    }

}