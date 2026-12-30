package org.tornotron.echno_backend.organization;

import org.tornotron.echno_backend.common.service.ReaderView;
import jakarta.validation.ConstraintViolationException;
import org.tornotron.echno_backend.common.payload.PayloadValidator;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.payload.PartialUpdateKeys;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.billing.dto.FeatureAccessResultDto;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.exception.SubscriptionAccessDeniedException;
import org.tornotron.echno_backend.common.enums.OrgRole;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.exception.DuplicateResourceException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.common.identity.EchnoOrgId;
import org.tornotron.echno_backend.common.identity.ExternalOrgId;
import org.tornotron.echno_backend.common.identity.IdentityProvider;
import org.tornotron.echno_backend.common.identity.link.IdentityLinks;
import org.tornotron.echno_backend.modules.access.api.AccessStartingRoles;
import org.tornotron.echno_backend.employee.EmployeeService;
import org.tornotron.echno_backend.employee.dto.EmployeeDto;
import org.tornotron.echno_backend.employee.dto.EmployeeJoinOrgDto;
import org.tornotron.echno_backend.organization.dto.OrganizationCreationDto;
import org.tornotron.echno_backend.organization.dto.OrganizationDto;
import org.tornotron.echno_backend.organization.dto.OrganizationPatchDto;
import org.tornotron.echno_backend.organization.dto.OrganizationSimpleDto;
import org.tornotron.echno_backend.billing.services.SubscriptionService;

import lombok.extern.slf4j.Slf4j;
import org.tornotron.echno_backend.user.User;
import org.tornotron.echno_backend.user.UserContextService;
import org.tornotron.echno_backend.organization.dto.DatasetConsentDto;
import org.tornotron.echno_backend.organization.dto.ClientRemarksSettingDto;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Service layer for managing organizations. This class encapsulates the business logic
 * for creating, retrieving, updating, and deleting organizations. It interacts with the
 * {@link OrganizationRepository} to perform database operations and uses
 * the organization mapper to map entities to DTOs.
 */
@Slf4j
@Service
public class OrganizationService {

    private static final String ORGANIZATION_FOLDER = "organizations";

    /** How long a signed logo URL on the summary list stays valid; the attachment mapper's figure. */
    private static final Duration LOGO_URL_VALIDITY = Duration.ofHours(1);

    /** The billing feature that covers creating an organization. */
    public static final String CREATE_ORGANIZATION_FEATURE = "CREATE_ORGANIZATION";

    private final OrganizationRepository repository;
    private final AttachmentService attachmentService;
    private final FileStorageService fileStorageService;
    private final IdentityProvider identityProvider;
    private final IdentityLinks identityLinks;
    private final AccessStartingRoles startingRoles;
    private final SubscriptionService subscriptionService;
    private final UserContextService userContextService;
    private final EmployeeService employeeService;
    private final org.tornotron.echno_backend.organization.mapper.OrganizationMapper organizationMapper;
    private final org.tornotron.echno_backend.common.service.OrganizationSecurityService orgSecurity;
    private final OrganizationOnboardingSeeder onboardingSeeder;
    private final PayloadValidator payloadValidator;
    private final OrganizationProvisioning provisioning;
    private final ReaderView readerView;

    /**
     * Constructs an {@code OrganizationService} with the necessary dependencies.
     * @param repository The repository for accessing organization data.
     * @param attachmentService The service for managing attachments.
     * @param fileStorageService The service for file storage operations.
     * @param identityProvider The identity provider organizations are created at.
     * @param identityLinks    Records which organization at the provider a new organization is.
     * @param startingRoles    Gives a new organization its roles.
     * @param subscriptionService The service for handling subscription billing.
     * @param onboardingSeeder Seeds the per-organization finance defaults for a new organization.
     * @param payloadValidator Runs the create payload's own constraints.
     * @param readerView       Whether the caller receives an organization's roster and project tree.
     */
    public OrganizationService(OrganizationRepository repository, AttachmentService attachmentService, FileStorageService fileStorageService, IdentityProvider identityProvider, IdentityLinks identityLinks, AccessStartingRoles startingRoles, SubscriptionService subscriptionService, UserContextService userContextService, EmployeeService employeeService, org.tornotron.echno_backend.organization.mapper.OrganizationMapper organizationMapper, org.tornotron.echno_backend.common.service.OrganizationSecurityService orgSecurity, OrganizationOnboardingSeeder onboardingSeeder, PayloadValidator payloadValidator, ReaderView readerView) {
        this.repository = repository;
        this.attachmentService = attachmentService;
        this.fileStorageService = fileStorageService;
        this.identityProvider = identityProvider;
        this.identityLinks = identityLinks;
        this.startingRoles = startingRoles;
        this.subscriptionService = subscriptionService;
        this.userContextService = userContextService;
        this.employeeService = employeeService;
        this.organizationMapper = organizationMapper;
        this.orgSecurity = orgSecurity;
        this.onboardingSeeder = onboardingSeeder;
        this.payloadValidator = payloadValidator;
        this.provisioning = new OrganizationProvisioning(repository, startingRoles, onboardingSeeder);
        this.readerView = readerView;
    }

    /**
     * Applies the CREATE_ORGANIZATION entitlement.
     *
     * <p>The limit is how many organizations an account has, and the first one counts toward it:
     * a plan whose limit is 3 lets its holder have 3 organizations in all, the first included
     * (#1161). It is measured as the number of organizations that record the caller as their
     * creator, read from the organization table at the moment of the check. That figure needs no
     * bookkeeping to stay right: a creation adds a row, a deletion removes one, and nothing depends
     * on a usage record having been written against the right organization at the right time.
     * The feature's quota period is therefore not consulted; an organization limit that reset
     * each period would let an account accumulate organizations without bound.
     *
     * <p>Having no plan does not stop the first creation. Creating an organization is how a new
     * account bootstraps itself: a self-registered user holds no subscription and belongs to
     * nothing, so requiring a plan for the first creation leaves the account with no action it can
     * take and no way to buy one. Once the caller has an organization, every further one goes
     * through the feature check on the plan of the organization they are acting in, and that check
     * counts the first.
     *
     * <p>This lives in the service rather than on the controllers because both entry points, web
     * and mobile, create through here, and the fact the rule turns on (how many organizations this
     * user has created) is only known at this level.
     *
     * <p>The read and the insert it guards run in one transaction against CockroachDB, whose
     * isolation is SERIALIZABLE, so two concurrent creations by the same user cannot both pass on
     * the same count: the second insert invalidates the other's read and that transaction retries,
     * by which point the first organization exists and is counted.
     *
     * <p>Deleting an organization gives its place back, the first one's included, because the
     * deleted row is no longer counted. A user who deletes the only organization they made can
     * create another without a plan, which is the answer a mistaken first creation deserves.
     *
     * @param currentUser The user creating the organization.
     * @throws SubscriptionAccessDeniedException if they already have an organization and their plan
     *         does not cover one more.
     */
    private void requireCreateOrganizationEntitlement(User currentUser) {
        FeatureAccessResultDto access = createOrganizationAccess(currentUser);
        if (!access.allowed()) {
            throw new SubscriptionAccessDeniedException(
                    explainOrganizationDenial(access), CREATE_ORGANIZATION_FEATURE, access);
        }
    }

    /**
     * Whether the given user may create one more organization, by the rule
     * {@link #requireCreateOrganizationEntitlement} enforces: allowed outright while they have
     * none, and otherwise the plan of the organization they are acting in, checked against the
     * number of organizations they created that still exist. The feature-access endpoint answers
     * CREATE_ORGANIZATION through here so that what it reports is what a creation would meet.
     *
     * @param currentUser The user who would create the organization.
     * @return The access result; for a quota, its current usage is the user's organization count.
     */
    @Transactional(readOnly = true)
    public FeatureAccessResultDto createOrganizationAccess(User currentUser) {
        long owned = repository.countByCreatorId(currentUser.getId().intValue());
        if (owned == 0) {
            log.info("User {} has no organization yet; the first needs no subscription", currentUser.getId());
            return FeatureAccessResultDto.unmetered();
        }

        // The limit belongs to the organization the caller is acting in, since that is what
        // holds the plan.
        Long organizationId = billingOrganizationId(currentUser);
        return organizationId == null
                ? FeatureAccessResultDto.noOrganization()
                : subscriptionService.checkFeatureAccess(organizationId, CREATE_ORGANIZATION_FEATURE, owned);
    }

    /**
     * Turns a refused entitlement into something the person who hit it can act on.
     *
     * <p>The generic result carries a {@code reason} written for a log reader, and for the case
     * that matters most here it reads "No active subscription": true, and useless to someone who
     * has never been asked to subscribe to anything and is looking at a button that stopped
     * working. What a caller needs is the limit, how many organizations they have against it, and
     * the fact that a plan governs it.
     *
     * <p>Two shapes reach this. A quota result knows the numbers, so the message quotes them. A
     * refusal for any other reason, including the account having no plan at all, does not, so it
     * says what governs the decision without inventing a figure.
     *
     * @param access The refused access result.
     * @return A message naming what was exceeded, or what governs the decision when no limit is known.
     */
    private String explainOrganizationDenial(FeatureAccessResultDto access) {
        Long limit = access.quotaLimit();
        if (limit != null) {
            Long used = access.currentUsage();
            return "Your plan covers " + limit + (limit == 1L ? " organization" : " organizations")
                    + " in total, your first one included, and you already have " + (used == null ? limit : used)
                    + ". Moving to a plan with a higher organization limit will let you create another.";
        }
        return "Creating a second organization needs a plan that covers more than one, and this "
                + "account is not on one. Your first organization needed no plan, and it counts "
                + "toward the organization limit of any plan you choose.";
    }

    /**
     * Creates and persists a new organization based on the provided data.
     * @param organizationCreationDto A DTO containing the details for the new organization.
     * @return An {@link OrganizationSimpleDto} representing the newly created organization.
     * @throws ConstraintViolationException if the payload fails its own constraints.
     */
    @Transactional
    public OrganizationSimpleDto addOrganization(OrganizationCreationDto organizationCreationDto, List<MultipartFile> attachments) {
        payloadValidator.requireValid(organizationCreationDto);
        if(repository.existsByOrganizationEmail(organizationCreationDto.organizationEmail())){
            throw new DuplicateResourceException("Organization with email '" + organizationCreationDto.organizationEmail() + "' already exists");
        }
        User currentUser = userContextService.getCurrentUser();
        if (currentUser == null) {
            throw new AccessDeniedException(
                    "Your account is not provisioned yet, so an organization cannot be created for it");
        }
        requireCreateOrganizationEntitlement(currentUser);
        Organization savedOrganization = provisioning.provision(organizationCreationDto, currentUser.getId());

        // Create it at the identity provider BEFORE joining the organization
        ExternalOrgId providerOrganization = identityProvider.createOrganization(
                new EchnoOrgId(savedOrganization.getId()),
                savedOrganization.getOrganizationName()
        );
        identityLinks.linkOrganization(providerOrganization, savedOrganization.getId());

        EmployeeJoinOrgDto joinOrgDto = EmployeeJoinOrgDto.builder().build();
        EmployeeDto employeeDto = employeeService.joinOrganization(currentUser.getId(), savedOrganization.getId(), joinOrgDto);
        TenantContext.setCurrentOrgId(savedOrganization.getId());

        // Make the creator the System Admin of the organization they just created. This is the
        // linchpin of self-service onboarding: the role assignment, and the old role row kept in step
        // with it, give them ORG_{id}_ROLE_system-admin on their next request, so they can administer
        // their own org. It runs in this transaction, so a failure rolls the creation back and the
        // caller sees the error rather than an org whose creator cannot manage it.
        employeeService.assignOrgRoleAsSystem(employeeDto.id(), OrgRole.SYSTEM_ADMIN);

        if (attachments != null && !attachments.isEmpty()) {
            attachmentService.uploadAttachments(attachments, "ORGANIZATION", savedOrganization.getId(), ORGANIZATION_FOLDER);
        }

        // Nothing is metered here. The CREATE_ORGANIZATION limit is the number of organizations
        // that record this user as their creator, and the row just saved is the whole of that
        // record, the first organization's included. See requireCreateOrganizationEntitlement.

        return organizationMapper.toSimpleDto(savedOrganization);
    }

    /**
     * The organization whose plan governs what the caller may create: the one in context, or
     * failing that the caller's default. Null when the caller belongs to nothing yet.
     */
    private static Long billingOrganizationId(User currentUser) {
        return TenantContext.getCurrentOrgId() != null
                ? TenantContext.getCurrentOrgId()
                : currentUser.getDefaultOrganizationId();
    }

    /**
     * Retrieves the organizations the currently authenticated user belongs to.
     *
     * <p>This method is the row filter for the organization picker, not the endpoint guard.
     * It resolves the caller from the security context and returns only organizations that
     * have an employee record for that user, so the caller's identity decides the result set
     * and a relaxed guard cannot widen it.
     *
     * @return A {@link List} of {@link OrganizationDto}s the caller is a member of, empty if none.
     */
    @Transactional(readOnly = true)
    public List<OrganizationDto> getAllOrganization() {
        User user = userContextService.getCurrentUser();
        if (user == null) {
            // Authenticated against Keycloak but with no local user record yet, which happens
            // between first login and the user being provisioned. They belong to nothing yet.
            return List.of();
        }
        Long callerId = user.getId();
        return repository.findAllByUserEmail(user.getEmail()).stream()
                .map(org -> asReadBy(org, callerId))
                .collect(Collectors.toList());
    }

    /**
     * The same organizations as {@link #getAllOrganization}, without their contents.
     *
     * <p>{@link OrganizationDto} carries every project in the organization, every project carries
     * its team, its tasks and its attachments, and every task carries its own issues, assignees
     * and attachments. So the organization picker, which needs a name and a logo, pulls the whole
     * tenant for each organization the caller belongs to.
     *
     * <p>{@link OrganizationSimpleDto} is exactly the scalar half and already exists, so this
     * reuses it rather than declaring a byte-identical twin under a second name. Its other use is
     * as the reply to a create or an update, which is a different question about the same shape.
     * The cards page also renders how many employees and projects each organization has and its
     * logo; those are read for the whole list in one query and resolved through
     * {@link OrganizationSummaryLookup}, the logo URL the same way the attachment mapper signs one.
     *
     * <p>Offered alongside {@link #getAllOrganization} rather than replacing it: the published
     * contract is hand-maintained, so moving an endpoint over is a decision per endpoint.
     *
     * @return The organizations the caller is a member of, without their contents, empty if none.
     */
    @Transactional(readOnly = true)
    public List<OrganizationSimpleDto> getAllOrganizationsSummary() {
        User user = userContextService.getCurrentUser();
        if (user == null) {
            return List.of();
        }
        List<Organization> organizations = repository.findAllByUserEmail(user.getEmail());
        OrganizationSummaryLookup totals = summaryTotalsFor(organizations);
        return organizations.stream()
                .map(org -> organizationMapper.toSummaryDto(org, totals))
                .collect(Collectors.toList());
    }

    /**
     * Reads the employee count, the project count and the logo for a list of organizations, in
     * one query, and signs each logo key into a download URL.
     *
     * @param organizations The organizations being converted, already checked for membership.
     * @return Their derived figures.
     */
    private OrganizationSummaryLookup summaryTotalsFor(Collection<Organization> organizations) {
        List<Long> ids = organizations.stream()
                .map(Organization::getId)
                .filter(Objects::nonNull)
                .toList();
        if (ids.isEmpty()) {
            return OrganizationSummaryLookup.none();
        }
        List<OrganizationSummaryTotals> rows = repository.summaryTotalsByOrganizationIds(ids).stream()
                .map(OrganizationSummaryTotals::fromRow)
                .toList();
        return OrganizationSummaryLookup.of(rows,
                key -> fileStorageService.generateDownloadUrl(key, LOGO_URL_VALIDITY));
    }

    /**
     * Retrieves a list of all organizations created by a specific user.
     * @param creatorId The ID of the user who created the organizations.
     * @return A {@link List} of {@link OrganizationDto}s.
     */
    @Transactional(readOnly = true)
    public List<OrganizationDto> getAllOrganizationsByCreatorId(Integer creatorId) {
        Long callerId = userContextService.getCurrentUserId();
        return repository.findOrganizationsByCreatorId(creatorId)
                .stream()
                .map(org -> asReadBy(org, callerId))
                .collect(Collectors.toList());
    }

    /**
     * Retrieves a single organization by its unique identifier.
     * @param id The ID of the organization to retrieve.
     * @return An {@link OrganizationDto} containing the organization's details.
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional(readOnly = true)
    public OrganizationDto getAnOrganization(Long id) {
        Long callerId = userContextService.getCurrentUserId();
        OrganizationDto organizationDto = repository.findById(id)
                .map(org -> asReadBy(org, callerId))
                .orElse(null);
        if(organizationDto == null) {
            throw new ResourceNotFoundException("Organization with ID " + id + " was not found");
        } else {
            return organizationDto;
        }
    }

    /**
     * Partially updates an existing organization. This method applies updates to specific fields
     * of an organization as provided in the updates map.
     * @param updates A {@link Map} where keys are the field names to update and values are the new values.
     * @param id The ID of the organization to update.
     * @param attachments Files to attach, or null when the request carried no attachments part.
     * @param entityType What the uploaded files are, for example ORGANIZATION_LOGO.
     * @return An {@link OrganizationSimpleDto} representing the updated organization.
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional
    public OrganizationSimpleDto partialUpdateAnOrganization(Map<String, Object> updates, Long id,List<MultipartFile> attachments,String entityType) {
       Organization organization = repository.findById(id)
               .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + id + " was not found"));
       partialUpdateAnOrganization(updates,organization);

       // The attachments part is optional, and Spring hands back null rather than an empty list
       // when a multipart request omits it. Every organization edit that does not also replace
       // the logo arrives that way, which is most of them.
       if (attachments != null) {
           for (MultipartFile att : attachments) {
               Attachment attachment = attachmentService.uploadAttachment(att,entityType,id,ORGANIZATION_FOLDER);
               organization.addAttachment(attachment);
           }
       }
        return organizationMapper.toSimpleDto(repository.save(organization));
    }

    private void partialUpdateAnOrganization(Map<String, Object> updates, Organization organization) {
        updates.forEach((key, value) -> {
            switch (key) {
                case "organizationName":
                    organization.setOrganizationName((String) value);
                    break;
                case "organizationAddress":
                    organization.setOrganizationAddress((String) value);
                    break;
                case "organizationEmail":
                    organization.setOrganizationEmail((String) value);
                    break;
                case "organizationPhone":
                    organization.setOrganizationPhone((String) value);
                    break;
                case "organizationWebsite":
                    organization.setOrganizationWebsite((String) value);
                    break;
                case "organizationLogo":
                    organization.setOrganizationLogo((String) value);
                    break;
                default:
                    // Nothing is dropped on purpose here. The one key echno-core sends that this
                    // endpoint has no field for is isActive, behind an "Active Organization"
                    // checkbox that no route can currently honour, and a warning naming it is the
                    // point. See echno-core#57.
                    PartialUpdateKeys.reportUnknown(log, "organization", organization.getId(), key);
                    break;
            }
        });
    }

    /**
     * Reads the organization's dataset-consent flag.
     *
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional(readOnly = true)
    public DatasetConsentDto getDatasetConsent(Long id) {
        Organization organization = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + id + " was not found"));
        return new DatasetConsentDto(organization.getId(), organization.isDatasetConsent());
    }

    /**
     * Records or withdraws the organization's consent to dataset export of its inspection
     * evidence.
     *
     * <p>Kept out of {@link #partialUpdateAnOrganization} on purpose: that path is open to
     * hr-admin and takes a free map of fields, while consent is a legal statement about the
     * client's data that only the organization's system-admin may make. The change is logged
     * with the actor so the toggle can be traced; there is no audit table on organization
     * settings to write to.
     *
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional
    public DatasetConsentDto setDatasetConsent(Long id, boolean datasetConsent) {
        // Resolve who is making the statement before anything changes, so the record of the
        // change always names an actor: the local user where one exists, otherwise the
        // authenticated subject.
        String actor = consentActor();
        Organization organization = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + id + " was not found"));
        boolean previous = organization.isDatasetConsent();
        organization.setDatasetConsent(datasetConsent);
        Organization saved = repository.save(organization);
        log.info("Dataset consent for organization {} set to {} (was {}) by {}",
                id, datasetConsent, previous, actor);
        return new DatasetConsentDto(saved.getId(), saved.isDatasetConsent());
    }

    /**
     * Reads whether an open client remark holds its item in the organization.
     *
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional(readOnly = true)
    public ClientRemarksSettingDto getClientRemarksSetting(Long id) {
        Organization organization = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + id + " was not found"));
        return new ClientRemarksSettingDto(organization.getId(), organization.isClientRemarksBlockChanges());
    }

    /**
     * Sets whether an open client remark holds its item. Kept out of {@link #partialUpdateAnOrganization}
     * for the reason dataset consent is: it is the organization admin's rule, not a field of the profile
     * the HR admin edits. The change is logged with the actor.
     *
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional
    public ClientRemarksSettingDto setClientRemarksSetting(Long id, boolean blockChanges) {
        String actor = consentActor();
        Organization organization = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + id + " was not found"));
        boolean previous = organization.isClientRemarksBlockChanges();
        organization.setClientRemarksBlockChanges(blockChanges);
        Organization saved = repository.save(organization);
        log.info("Client remarks hold their items in organization {} set to {} (was {}) by {}",
                id, blockChanges, previous, actor);
        return new ClientRemarksSettingDto(saved.getId(), saved.isClientRemarksBlockChanges());
    }

    private String consentActor() {
        Long userId = userContextService.getCurrentUserId();
        if (userId != null) {
            return "user " + userId;
        }
        String subject = userContextService.currentSubject();
        if (subject != null && !subject.isBlank()) {
            return "subject " + subject;
        }
        throw new AccessDeniedException("Dataset consent can only be changed by an identified user");
    }

    /**
     * Performs a batch update on multiple organizations.
     * @param updates A list of {@link OrganizationPatchDto} objects, each containing the ID of the
     *                organization to update and a map of the updates to apply.
     */
    @Transactional
    public void batchUpdateOrganization(List<OrganizationPatchDto> updates) {
        // Organization is the tenant root, not a TenantScopedEntity, so neither the
        // org filter nor the fail-closed load listener guards it. Authorize each id
        // here: the caller must be a member of that organization, mirroring the
        // single-organization DELETE endpoint. Without this a
        // member of one organization could patch another organization by id.
        updates.forEach(update -> {
            if (!orgSecurity.isMember(update.id())) {
                throw new org.tornotron.echno_backend.common.exception.TenantAccessDeniedException(
                        "Not permitted to update organization " + update.id());
            }
        });

        List<Long> organizationIds = updates.stream().map(OrganizationPatchDto::id).collect(Collectors.toList());
        List<Organization> organizations = repository.findAllById(organizationIds);

        Map<Long, Organization> organizationMap = organizations.stream().collect(Collectors.toMap(Organization::getId, organization -> organization));

        updates.forEach(update -> {
            Organization organization = organizationMap.get(update.id());
            if (organization != null) {
                partialUpdateAnOrganization(update.updates(), organization);
            }
        });

        repository.saveAll(organizations);
    }

    /**
     * Deletes an organization from the database.
     * @param id The ID of the organization to delete.
     * @throws ResourceNotFoundException if no organization with the given ID is found.
     */
    @Transactional
    public void deleteAnOrganization(Long id) {
        Organization organization = repository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Organization with ID " + id + " was not found"));

        try {
            identityProvider.deleteOrganization(new EchnoOrgId(id));
        } catch (Exception e) {
            log.error("Failed to delete organization {} at the identity provider: {}",
                    id, e.getMessage());
        }

        // Removing the row is also what gives its place in the creator's organization limit
        // back: the limit counts the organizations that exist, so there is no usage to refund.
        repository.deleteById(id);
    }

    /**
     * An organization as the caller may read it. Its roster and project tree, which carry every
     * employee's record and every project's team, tasks and files, go only to a caller who reads that
     * organization's staff directory. Anyone else, such as a client or owner, gets the organization
     * without them, the shape another organization in a membership list already has.
     */
    private OrganizationDto asReadBy(Organization organization, Long callerId) {
        return readerView.readsDirectoryOf(organization, callerId)
                ? organizationMapper.toDto(organization)
                : organizationMapper.toMembershipDto(organization);
    }
}
