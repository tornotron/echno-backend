package org.tornotron.echno_backend.common.service;

import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.dto.StoredFile;
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.RegisterUploadRequest;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.dto.AttachmentDocumentMetadataDto;
import org.tornotron.echno_backend.common.dto.AttachmentOwner;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.mapper.AttachmentMapper;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.issue.IssueRepository;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.task.TaskRepository;
import org.tornotron.echno_backend.user.UserRepository;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Autowired;
import org.tornotron.echno_backend.common.time.SiteClock;
import org.tornotron.echno_backend.common.time.SiteClockConfiguration;

/**
 * Service for managing attachments across different modules.
 * Combines file storage operations with attachment record management.
 */
@Slf4j
@Service
public class AttachmentService {

    // Pre-signed upload URLs are single-purpose and short-lived; long enough for
    // a large file on a slow site connection, not long enough to be worth reusing.
    private static final java.time.Duration UPLOAD_URL_EXPIRY = java.time.Duration.ofMinutes(15);

    /** Ceiling on the expiring-documents read, so the response stays bounded as history grows. */
    private static final int MAX_EXPIRING_DOCUMENTS = 500;

    /** The folder a task's files go in, which is how a task owner is told apart. */
    private static final String TASK_FOLDER = "task";

    /** The entity type a leave request's supporting documents are filed under. */
    public static final String LEAVE_REQUEST_ENTITY_TYPE = "LEAVE_REQUEST";

    /**
     * Entity types whose files only their own module's endpoints may touch.
     *
     * <p>The generic attachment endpoints check the caller's {@code documents} permission and
     * nothing about the record, and every employee holds that permission, so any employee could
     * list, add to or delete any record's files by naming its type and id. That is acceptable for
     * a project photo and not for a medical certificate on somebody's leave request. A type listed
     * here is refused by the generic endpoints and served by its module, which checks who is
     * asking against the record itself.
     */
    public static final Set<String> MODULE_ONLY_ENTITY_TYPES = Set.of(LEAVE_REQUEST_ENTITY_TYPE);

    private final AttachmentRepository attachmentRepository;
    private final FileStorageService fileStorageService;
    private final ProjectRepository projectRepository;
    private final TaskRepository taskRepository;
    private final IssueRepository issueRepository;
    private final UserRepository userRepository;
    private final AttendanceRepository attendanceRepository;
    private final TenantEntityHelper tenantEntityHelper;
    private final AttachmentMapper attachmentMapper;
    private final ClientRemarkGate clientRemarkGate;

    /** "Today" is a site date, so it is read in the sites' zone (#1109). */
    private Clock siteClock = SiteClockConfiguration.defaultClock();

    // Optional so a test context that imports this class alone keeps the default site zone.
    @Autowired(required = false)
    void setSiteClock(@SiteClock Clock siteClock) {
        this.siteClock = siteClock;
    }

    public AttachmentService(AttachmentRepository attachmentRepository, FileStorageService fileStorageService, ProjectRepository projectRepository, TaskRepository taskRepository, IssueRepository issueRepository, UserRepository userRepository, AttendanceRepository attendanceRepository, TenantEntityHelper tenantEntityHelper, AttachmentMapper attachmentMapper, ClientRemarkGate clientRemarkGate) {
        this.attachmentMapper = attachmentMapper;
        this.clientRemarkGate = clientRemarkGate;
        this.attachmentRepository = attachmentRepository;
        this.fileStorageService = fileStorageService;
        this.projectRepository = projectRepository;
        this.taskRepository = taskRepository;
        this.issueRepository = issueRepository;
        this.userRepository = userRepository;
        this.attendanceRepository = attendanceRepository;
        this.tenantEntityHelper = tenantEntityHelper;
    }

    /**
     * Uploads files and creates attachment records for an entity.
     *
     * @param files      The files to upload
     * @param entityType The type of entity (e.g., "PROJECT", "TASK")
     * @param entityId   The ID of the entity
     * @param folder     The storage folder for the files
     * @return List of created Attachment entities
     */
    @Transactional
    public List<Attachment> uploadAttachments(List<MultipartFile> files, String entityType, Long entityId, String folder) {
        return uploadAttachments(files, AttachmentOwner.of(entityType, entityId), folder);
    }

    /**
     * Uploads files and creates attachment records against a record identified by either key.
     *
     * @param files  The files to upload
     * @param owner  The record the files belong to
     * @param folder The storage folder for the files
     * @return List of created Attachment entities
     */
    @Transactional
    public List<Attachment> uploadAttachments(List<MultipartFile> files, AttachmentOwner owner, String folder) {
        if (files == null || files.isEmpty()) {
            return List.of();
        }
        holdWhileClientRemarkOpen(owner);

        validateNoDuplicateFiles(files);
        validateNoExistingAttachments(files, owner);

        List<Attachment> attachments = new ArrayList<>();
        List<StoredFile> storedFiles = fileStorageService.uploadFiles(files, folder);

        for (int i = 0; i < storedFiles.size(); i++) {
            StoredFile storedFile = storedFiles.get(i);
            MultipartFile originalFile = files.get(i);

            Attachment attachment = new Attachment();
            applyOwner(attachment, owner);
            attachment.setStorageKey(storedFile.key());
            attachment.setContentType(storedFile.contentType());
            attachment.setFileSize(storedFile.size());
            attachment.setOriginalFilename(originalFile.getOriginalFilename());
            linkToEntity(attachment, folder, owner.entityId());
            attachment.setOrganization(tenantEntityHelper.resolveCurrentOrganization());
            attachments.add(attachmentRepository.save(attachment));
        }

        return attachments;
    }

    /**
     * Uploads a single file and creates an attachment record.
     *
     * @param file       The file to upload
     * @param entityType The type of entity
     * @param entityId   The ID of the entity
     * @param folder     The storage folder
     * @return The created Attachment entity
     */
    @Transactional
    public Attachment uploadAttachment(MultipartFile file, String entityType, Long entityId, String folder) {
        AttachmentOwner owner = AttachmentOwner.of(entityType, entityId);
        holdWhileClientRemarkOpen(owner);
        validateNoExistingAttachments(List.of(file), owner);

        StoredFile storedFile = fileStorageService.uploadFile(file, folder);

        Attachment attachment = new Attachment();
        applyOwner(attachment, owner);
        attachment.setStorageKey(storedFile.key());
        attachment.setContentType(storedFile.contentType());
        attachment.setFileSize(storedFile.size());
        attachment.setOriginalFilename(file.getOriginalFilename());
        linkToEntity(attachment, folder, entityId);
        attachment.setOrganization(tenantEntityHelper.resolveCurrentOrganization());

        return attachmentRepository.save(attachment);
    }

    /**
     * Retrieves all attachments for an entity.
     *
     * @param entityType The type of entity
     * @param entityId   The ID of the entity
     * @return List of attachments, oldest first
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getAttachments(String entityType, Long entityId) {
        return toDtos(attachmentRepository.findByEntityTypeAndEntityIdOrderByIdAsc(entityType, entityId));
    }

    /**
     * Retrieves all attachments filed against a UUID-keyed record.
     *
     * @param entityType The type of entity
     * @param entityUuid The UUID of the entity
     * @return List of attachments, oldest first
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getAttachments(String entityType, UUID entityUuid) {
        return toDtos(attachmentRepository.findByEntityTypeAndEntityUuidOrderByIdAsc(entityType, entityUuid));
    }

    /**
     * Retrieves attachments of the current organization by id, whatever they are filed against.
     * Ids from another organization are left out.
     *
     * @param ids The attachment ids
     * @return The attachments found, oldest first
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getAttachments(Collection<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        return toDtos(attachmentRepository.findByIdInAndOrganization_IdOrderByIdAsc(ids, TenantContext.getCurrentOrgId()));
    }

    private List<AttachmentDto> toDtos(List<Attachment> attachments) {
        return attachments.stream()
                .map(attachment -> {
                    AttachmentDto.AttachmentDtoBuilder dto = AttachmentDto.builder();
                    dto.id(attachment.getId());
                    dto.entityType(attachment.getEntityType());
                    dto.contentType(attachment.getContentType());
                    dto.fileSize(attachment.getFileSize());
                    dto.fileName(attachment.getOriginalFilename());
                    dto.url(fileStorageService.generateDownloadUrl(attachment.getStorageKey(), Duration.ofHours(1)));
                    dto.createdAt(attachment.getCreatedAt().toString());
                    dto.documentType(attachment.getDocumentType());
                    dto.issuedOn(attachment.getIssuedOn());
                    dto.expiresOn(attachment.getExpiresOn());
                    dto.sharedWithClient(attachment.isSharedWithClient());
                    AttachmentMapper.fillExpiry(attachment.getExpiresOn(), dto, LocalDate.now(siteClock));
                    return dto.build();
                }).toList();
    }

    /**
     * Records what kind of document an uploaded file is and when it stops being valid.
     *
     * <p>Separate from the upload so it serves both upload paths and every entity that files
     * documents, rather than being bolted onto the asset half of one of them. The two columns
     * it writes are the only part of "documents with expiry tracking" the generic attachment
     * table did not already have.
     *
     * @param attachmentId The attachment to annotate
     * @param metadata     The document type and dates, any of which may be null to clear
     * @return The updated attachment as a DTO
     * @throws ResourceNotFoundException if no such attachment exists in the caller's organization
     */
    @Transactional
    public AttachmentDto updateDocumentMetadata(Long attachmentId, AttachmentDocumentMetadataDto metadata) {
        Attachment attachment = requireInTenant(attachmentId);
        holdWhileOwnerHasOpenClientRemark(attachment);
        attachment.setDocumentType(metadata.documentType());
        attachment.setIssuedOn(metadata.issuedOn());
        attachment.setExpiresOn(metadata.expiresOn());
        return attachmentMapper.toDto(attachmentRepository.save(attachment));
    }

    /**
     * Shares a file with the client or owner of its project, or stops sharing it. A client or owner
     * reads only shared files, on the projects they are a member of.
     *
     * @param attachmentId The attachment to share or unshare
     * @param shared       Whether the client or owner may read it
     * @return The updated attachment as a DTO
     * @throws ResourceNotFoundException if no such attachment exists in the caller's organization
     */
    @Transactional
    public AttachmentDto setSharedWithClient(Long attachmentId, boolean shared) {
        Attachment attachment = requireInTenant(attachmentId);
        holdWhileOwnerHasOpenClientRemark(attachment);
        attachment.setSharedWithClient(shared);
        return attachmentMapper.toDto(attachmentRepository.save(attachment));
    }

    /**
     * Documents of one entity type expiring on or before a cutoff, soonest first, for the
     * caller's organization. Already-expired documents are included.
     *
     * @param entityType The attachment entity type, for example ASSET_DOCUMENTS
     * @param cutoff     The latest expiry date to include
     * @return The matching documents, capped at {@link #MAX_EXPIRING_DOCUMENTS}
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getExpiringDocuments(String entityType, LocalDate cutoff) {
        return attachmentRepository
                .findByEntityTypeAndOrganization_IdAndExpiresOnLessThanEqualOrderByExpiresOnAscIdAsc(
                        entityType, TenantContext.getCurrentOrgId(), cutoff,
                        org.springframework.data.domain.PageRequest.of(0, MAX_EXPIRING_DOCUMENTS))
                .stream()
                .map(attachmentMapper::toDto)
                .toList();
    }

    /**
     * How many attachments of one type expire in a range, by the same conditions as the expiring
     * listing and without its cap (#1130).
     *
     * @param from  earliest expiry counted, inclusive; null for no lower bound
     * @param to    latest expiry counted, inclusive
     * @param among a condition on the attachment, or null for every one in the organization
     */
    @Transactional(readOnly = true)
    public long countExpiringDocuments(String entityType, LocalDate from, LocalDate to,
                                       Specification<Attachment> among) {
        Specification<Attachment> expiring = (root, query, cb) -> cb.and(
                cb.equal(root.get("entityType"), entityType),
                cb.equal(root.get("organization").get("id"), TenantContext.getCurrentOrgId()),
                cb.lessThanOrEqualTo(root.get("expiresOn"), to),
                from == null ? cb.conjunction() : cb.greaterThanOrEqualTo(root.get("expiresOn"), from));
        return attachmentRepository.count(among == null ? expiring : expiring.and(among));
    }

    /**
     * The same documents, narrowed to those {@code among} admits, for a caller who may see only some of
     * the records they are filed against. The narrowing is part of the query, so the cap counts only
     * documents the caller may see.
     *
     * @param among A condition on the attachment, typically on the record it is filed against
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> getExpiringDocuments(String entityType, LocalDate cutoff,
                                                    Specification<Attachment> among) {
        Specification<Attachment> expiring = (root, query, cb) -> cb.and(
                cb.equal(root.get("entityType"), entityType),
                cb.equal(root.get("organization").get("id"), TenantContext.getCurrentOrgId()),
                cb.lessThanOrEqualTo(root.get("expiresOn"), cutoff));
        return attachmentRepository
                .findAll(expiring.and(among), PageRequest.of(0, MAX_EXPIRING_DOCUMENTS,
                        Sort.by(Sort.Order.asc("expiresOn"), Sort.Order.asc("id"))))
                .stream()
                .map(attachmentMapper::toDto)
                .toList();
    }

    /**
     * Refuses an entity type the generic attachment endpoints may not touch.
     *
     * @param entityType The type named in the request path
     * @throws InvalidRequestException if the type's files are only reachable through its module
     */
    public void requireOpenToGenericApi(String entityType) {
        if (isModuleOnly(entityType)) {
            throw new InvalidRequestException("Attachments of type " + entityType
                    + " are managed through their own module's endpoints, not the generic attachment API");
        }
    }

    /**
     * Refuses an attachment, by id, that the generic attachment endpoints may not touch. Answers
     * as though it did not exist, so the generic API does not confirm which ids are leave files.
     *
     * @param attachmentId The attachment named in the request path
     * @throws ResourceNotFoundException if the attachment is filed under a module-only type
     */
    @Transactional(readOnly = true)
    public void requireReachableFromGenericApi(Long attachmentId) {
        attachmentRepository.findByIdAndOrganization_Id(attachmentId, TenantContext.getCurrentOrgId())
                .filter(attachment -> isModuleOnly(attachment.getEntityType()))
                .ifPresent(attachment -> {
                    throw new ResourceNotFoundException("Attachment with ID " + attachmentId + " was not found");
                });
    }

    private static boolean isModuleOnly(String entityType) {
        return entityType != null && MODULE_ONLY_ENTITY_TYPES.stream().anyMatch(entityType::equalsIgnoreCase);
    }

    /**
     * Deletes a single attachment by ID, including the file from storage.
     *
     * <p>The attachment is looked up in the caller's organization only, so an id from another
     * organization reads as missing. A file filed against a record keyed by a UUID (an inspection's
     * evidence, a bill's documents) is refused here: those records delete their files through their
     * own endpoints, which run the checks the record needs (an evidence file a verdict rests on, a
     * region drawn on it). A file on a task, or on an issue raised against one, is refused while the
     * task has an open client remark.
     *
     * @param attachmentId The ID of the attachment to delete
     * @throws ResourceNotFoundException if no such attachment exists in the caller's organization
     * @throws InvalidRequestException   if the file belongs to a record that deletes its own files
     */
    @Transactional
    public void deleteAttachment(Long attachmentId) {
        Attachment attachment = requireInTenant(attachmentId);
        if (attachment.getEntityUuid() != null) {
            throw new InvalidRequestException("Attachment " + attachmentId + " is filed against "
                    + attachment.getEntityType() + " " + attachment.getEntityUuid()
                    + ", which deletes its files through its own endpoint.");
        }
        holdWhileOwnerHasOpenClientRemark(attachment);
        // Row first: a foreign key that refuses the delete must do so before the file is gone.
        attachmentRepository.delete(attachment);
        attachmentRepository.flush();
        deleteStoredFilesAfterCommit(Collections.singletonList(attachment.getStorageKey()));
    }

    private Attachment requireInTenant(Long attachmentId) {
        return attachmentRepository
                .findByIdAndOrganization_Id(attachmentId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Attachment with ID " + attachmentId + " was not found in this organization"));
    }

    /** The attachment entity type an inspection's evidence is filed under ({@code InspectionEvidence}). */
    static final String INSPECTION_EVIDENCE = "INSPECTION_EVIDENCE";

    /** The attachment entity type a bill's documents are filed under ({@code ContractBillDocument}). */
    static final String CONTRACT_BILL_DOCUMENT = "CONTRACT_BILL_DOCUMENT";

    /**
     * Refuses a change to a file whose record is held by an open client remark: a task's file, a
     * file on an issue raised against a task, an inspection's evidence, a bill's document. The
     * types are named here as strings because this service sits below the modules that own them;
     * {@code AttachmentOwnerHoldTest} keeps them equal to the modules' own constants.
     */
    private void holdWhileOwnerHasOpenClientRemark(Attachment attachment) {
        if (attachment.getTask() != null) {
            clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.TASK, attachment.getTask().getId());
        } else if (attachment.getIssue() != null && attachment.getIssue().getTask() != null) {
            clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.TASK, attachment.getIssue().getTask().getId());
        } else if (INSPECTION_EVIDENCE.equals(attachment.getEntityType())) {
            clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.INSPECTION, attachment.getEntityUuid());
        } else if (CONTRACT_BILL_DOCUMENT.equals(attachment.getEntityType())) {
            clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.BILL, attachment.getEntityUuid());
        }
    }

    /**
     * Deletes one attachment that is filed against a particular record, including its stored file.
     *
     * <p>Stricter than {@link #deleteAttachment(Long)}, which resolves by numeric id alone and so
     * lets a caller in one organization delete another's file, and lets a caller who may edit one
     * record delete a file belonging to a different one. This resolves the attachment through the
     * tenant-scoped finder and then checks it is actually the named record's, so the id in the
     * path has to agree with the record in the path.
     *
     * @param owner        The record the file must belong to
     * @param attachmentId The attachment to delete
     * @throws ResourceNotFoundException if no such attachment is filed against that record in the
     *                                   caller's organization
     */
    @Transactional
    public void deleteAttachmentOf(AttachmentOwner owner, Long attachmentId) {
        Attachment attachment = attachmentRepository
                .findByIdAndOrganization_Id(attachmentId, TenantContext.getCurrentOrgId())
                .filter(candidate -> owner.entityType().equals(candidate.getEntityType()))
                .filter(candidate -> owner.entityUuid() != null
                        ? owner.entityUuid().equals(candidate.getEntityUuid())
                        : owner.entityId().equals(candidate.getEntityId()))
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Attachment with ID " + attachmentId + " is not filed against "
                                + owner.entityType() + " " + owner.keyAsText()));
        attachmentRepository.delete(attachment);
        attachmentRepository.flush();
        deleteStoredFilesAfterCommit(Collections.singletonList(attachment.getStorageKey()));
    }

    /**
     * Deletes all attachments for an entity, including files from storage.
     *
     * @param entityType The type of entity
     * @param entityId   The ID of the entity
     */
    @Transactional
    public void deleteAllAttachments(String entityType, Long entityId) {
        List<Attachment> attachments = attachmentRepository.findByEntityTypeAndEntityId(entityType, entityId);

        List<String> keys = attachments.stream()
                .map(Attachment::getStorageKey)
                .toList();

        attachmentRepository.deleteByEntityTypeAndEntityId(entityType, entityId);
        deleteStoredFilesAfterCommit(keys);
    }

    /**
     * Deletes stored files once the surrounding transaction has committed.
     *
     * <p>A stored file cannot be restored by a rollback. Deleted inside the transaction, a caller
     * that fails after this point gets its attachment row back with no file behind it, and the
     * image answers 404 from then on. After the commit the row is certainly gone, so the worst a
     * failure here can leave is a file nothing points at, which is logged and harmless. It is not
     * rethrown: the caller's work has already committed and must not be reported as failed.
     *
     * @param keys The storage keys to delete
     */
    private void deleteStoredFilesAfterCommit(List<String> keys) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            deleteStoredFiles(keys);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                deleteStoredFiles(keys);
            }
        });
    }

    private void deleteStoredFiles(List<String> keys) {
        for (String key : keys) {
            try {
                fileStorageService.deleteFile(key);
            } catch (RuntimeException e) {
                log.warn("Attachment row is deleted but its stored file {} could not be: {}", key, e.getMessage());
            }
        }
    }

    /**
     * Checks if an entity has any attachments.
     *
     * @param entityType The type of entity
     * @param entityId   The ID of the entity
     * @return true if attachments exist
     */
    @Transactional(readOnly = true)
    public boolean hasAttachments(String entityType, Long entityId) {
        return attachmentRepository.existsByEntityTypeAndEntityId(entityType, entityId);
    }

    /**
     * Counts attachments for an entity.
     *
     * @param entityType The type of entity
     * @param entityId   The ID of the entity
     * @return Number of attachments
     */
    @Transactional(readOnly = true)
    public long countAttachments(String entityType, Long entityId) {
        return attachmentRepository.countByEntityTypeAndEntityId(entityType, entityId);
    }

    /**
     * Validates that the list contains no duplicate files.
     * A file is considered duplicate if it has the same filename AND size as another file.
     *
     * @param files The list of files to validate
     * @throws IllegalArgumentException if duplicate files are found
     */
    /**
     * Associates an attachment with its owning entity. Extracted so both the
     * streaming upload and the pre-signed upload paths record the association
     * the same way.
     *
     * <p>Every arm loads a {@code TenantScopedEntity}, so a caller-supplied id that belongs to
     * another organization is refused at the load boundary by {@code TenantIsolationLoadListener}
     * rather than quietly linked. There is deliberately no {@code organization} arm: the
     * attachment's organization is written by the caller of this method, from the tenant, on the
     * next line. The arm that used to be here loaded an {@code Organization} by the same
     * caller-supplied id and had its result overwritten immediately, so it changed nothing and
     * still had to be cleared as a suspect on every pass through this family. See issue #700.
     */
    /**
     * Refuses a file added to a task while the task has an open client remark. A task's files come
     * through here from the attachment API as well as from the task's own update, so the check sits
     * where both pass. Other records' writers ask the gate themselves.
     */
    private void holdWhileClientRemarkOpen(AttachmentOwner owner) {
        if (TASK_FOLDER.equals(owner.folder()) && owner.entityId() != null) {
            clientRemarkGate.requireNoOpenRemark(ClientRemarkItemType.TASK, owner.entityId());
        }
    }

    private void linkToEntity(Attachment attachment, String folder, Long entityId) {
        switch (folder) {
            case "project", "projects" -> attachment.setProject(projectRepository.findById(entityId).orElse(null));
            case "task" -> attachment.setTask(taskRepository.findById(entityId).orElse(null));
            case "issue" -> attachment.setIssue(issueRepository.findById(entityId).orElse(null));
            case "user" -> attachment.setUser(userRepository.findById(entityId).orElse(null));
            case "attendance" -> attachment.setAttendance(attendanceRepository.findById(entityId).orElse(null));
            default -> { }
        }
    }

    /**
     * Issues pre-signed upload URLs so a client uploads directly to storage.
     *
     * <p>The streaming path puts every byte through the API and the CDN in front
     * of it, which caps request bodies at 100 MB and times out at 100 seconds.
     * Site media routinely exceeds both. This path takes the file off the API
     * entirely; the client uploads to storage and then calls registerUploads.
     */
    public List<PresignedUpload> presignUploads(List<UploadRequest> requests, String entityType, Long entityId, String folder) {
        return presignUploads(requests, AttachmentOwner.of(entityType, entityId), folder);
    }

    /**
     * Issues pre-signed upload URLs for a record identified by either key.
     *
     * @param requests The files the client intends to upload
     * @param owner    The record the files will belong to
     * @param folder   The storage folder for the files
     * @return One short-lived upload URL per declared file
     */
    public List<PresignedUpload> presignUploads(List<UploadRequest> requests, AttachmentOwner owner, String folder) {
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }
        holdWhileClientRemarkOpen(owner);

        List<String> signatures = new ArrayList<>();
        List<PresignedUpload> presigned = new ArrayList<>();
        for (UploadRequest request : requests) {
            if (request.filename() == null || request.filename().isBlank()) {
                throw new IllegalArgumentException("Each upload request must specify a filename");
            }
            String signature = request.filename() + "_" + request.fileSize();
            if (!signatures.add(signature)) {
                throw new IllegalArgumentException(
                        "Upload request contains a duplicate file: '" + request.filename() + "'");
            }
            if (alreadyFiled(owner, request.filename(), request.fileSize())) {
                throw new IllegalArgumentException(
                        "An attachment named '" + request.filename() + "' already exists for this "
                                + owner.entityType().toLowerCase());
            }
            presigned.add(fileStorageService.generateUploadUrl(
                    folder, request.filename(), request.contentType(), UPLOAD_URL_EXPIRY));
        }
        return presigned;
    }

    /**
     * Records attachments the client has finished uploading directly to storage.
     *
     * <p>Each key must be one this service issued, and the object must actually
     * be present: the client's claim is verified against storage rather than
     * trusted, so a caller cannot register a row for an object that was never
     * uploaded.
     */
    public List<Attachment> registerUploads(List<RegisterUploadRequest> requests, String entityType, Long entityId, String folder) {
        return registerUploads(requests, AttachmentOwner.of(entityType, entityId), folder);
    }

    /**
     * Records attachments uploaded directly to storage for a record identified by either key.
     *
     * @param requests The storage keys the client says it has uploaded
     * @param owner    The record the files belong to
     * @param folder   The storage folder the files went into
     * @return The recorded attachments
     */
    public List<Attachment> registerUploads(List<RegisterUploadRequest> requests, AttachmentOwner owner, String folder) {
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }
        holdWhileClientRemarkOpen(owner);

        List<Attachment> attachments = new ArrayList<>();
        for (RegisterUploadRequest request : requests) {
            if (request.key() == null || request.key().isBlank()) {
                throw new IllegalArgumentException("Each registration request must reference a storage key");
            }
            if (!fileStorageService.objectExists(request.key())) {
                throw new IllegalArgumentException(
                        "No uploaded object was found in storage for key '" + request.key()
                                + "'; the upload may not have completed");
            }

            Attachment attachment = new Attachment();
            applyOwner(attachment, owner);
            attachment.setStorageKey(request.key());
            attachment.setContentType(request.contentType());
            attachment.setFileSize(request.fileSize());
            attachment.setOriginalFilename(request.filename());
            linkToEntity(attachment, folder, owner.entityId());
            attachment.setOrganization(tenantEntityHelper.resolveCurrentOrganization());
            attachments.add(attachmentRepository.save(attachment));
        }
        return attachments;
    }

    /**
     * Writes the owning record onto an attachment. The single place either key is set, so the
     * "exactly one of the two" rule the check constraint enforces cannot be broken by a path
     * that forgets to clear the other.
     */
    private static void applyOwner(Attachment attachment, AttachmentOwner owner) {
        attachment.setEntityType(owner.entityType());
        attachment.setEntityId(owner.entityId());
        attachment.setEntityUuid(owner.entityUuid());
    }

    /** Whether the record already carries a file of this name and size, on whichever key it uses. */
    private boolean alreadyFiled(AttachmentOwner owner, String filename, Long fileSize) {
        if (owner.entityUuid() != null) {
            return attachmentRepository.existsByEntityTypeAndEntityUuidAndOriginalFilenameAndFileSize(
                    owner.entityType(), owner.entityUuid(), filename, fileSize);
        }
        return attachmentRepository.existsByEntityTypeAndEntityIdAndOriginalFilenameAndFileSize(
                owner.entityType(), owner.entityId(), filename, fileSize);
    }

    private void validateNoExistingAttachments(List<MultipartFile> files, AttachmentOwner owner) {
        List<String> existing = new ArrayList<>();
        for (MultipartFile file : files) {
            if (alreadyFiled(owner, file.getOriginalFilename(), file.getSize())) {
                existing.add(file.getOriginalFilename());
            }
        }
        if (!existing.isEmpty()) {
            throw new IllegalArgumentException(
                    "An attachment already exists for the following file(s): " + String.join(", ", existing));
        }
    }

    private void validateNoDuplicateFiles(List<MultipartFile> files) {
        Set<String> fileSignatures = new HashSet<>();
        List<String> duplicates = new ArrayList<>();

        for (MultipartFile file : files) {
            String signature = file.getOriginalFilename() + "_" + file.getSize();
            if (!fileSignatures.add(signature)) {
                duplicates.add(file.getOriginalFilename());
            }
        }

        if (!duplicates.isEmpty()) {
            throw new IllegalArgumentException(
                    "Upload request contains duplicate file(s): " + String.join(", ", duplicates));
        }
    }
}
