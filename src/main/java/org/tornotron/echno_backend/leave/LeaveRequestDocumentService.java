package org.tornotron.echno_backend.leave;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.RegisterUploadRequest;
import org.tornotron.echno_backend.common.dto.StoredFile;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.leave.dto.LeaveRequestCreationDto;
import org.tornotron.echno_backend.leave.enums.LeaveStatus;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;

import java.util.ArrayList;
import java.util.List;

/**
 * A leave request's supporting documents: listing, adding and removing them, and refusing a
 * submission that needs one and has none.
 *
 * <p>Who may do what follows the request rather than the generic {@code documents} permission,
 * which every employee holds. Files are listed to whoever may open the request (the employee,
 * everybody in its approval chain, and the leave administrators), since the approver is the
 * person the certificate is for. They are added and removed by whoever may edit the request (the
 * employee, or a role that reaches other employees' leave), and only while it is a draft: once
 * submitted, the approver is deciding on what was attached, and a file removed after that would
 * leave an approved leave with no evidence behind it.
 *
 * <p>A leave whose policy asks for a document is therefore raised in three steps: create it as a
 * draft, attach the file against its id, then submit it.
 */
@Service
public class LeaveRequestDocumentService {

    private final LeaveRequestRepository requestRepository;
    private final AttachmentService attachmentService;
    private final FileStorageService fileStorageService;
    private final LeaveApprovalService approvalService;
    private final LeaveAccess leaveAccess;

    public LeaveRequestDocumentService(LeaveRequestRepository requestRepository,
                                       AttachmentService attachmentService,
                                       FileStorageService fileStorageService,
                                       LeaveApprovalService approvalService,
                                       LeaveAccess leaveAccess) {
        this.requestRepository = requestRepository;
        this.attachmentService = attachmentService;
        this.fileStorageService = fileStorageService;
        this.approvalService = approvalService;
        this.leaveAccess = leaveAccess;
    }

    /**
     * The request's documents, each with a time-limited download URL.
     *
     * @throws ResourceNotFoundException if no such request exists in this organization
     * @throws AccessDeniedException if the caller may not open the request
     */
    @Transactional(readOnly = true)
    public List<AttachmentDto> list(Long requestId) {
        LeaveRequest request = load(requestId);
        approvalService.requireMayReadRequest(request);
        return attachmentService.getAttachments(LeaveRequestDocuments.ENTITY_TYPE, requestId);
    }

    /**
     * Uploads files through the API and files them against a draft request.
     *
     * @throws InvalidRequestException if the request is not a draft, no file was sent, a file
     *     is not a PDF, JPEG or PNG within the size limit, or one of the same name and size is
     *     already attached
     */
    @Transactional
    public List<AttachmentDto> upload(Long requestId, List<MultipartFile> files) {
        requireOpenForDocuments(load(requestId));
        if (files == null || files.isEmpty()) {
            throw new InvalidRequestException("Send at least one file in the attachments part");
        }
        files.forEach(file -> LeaveRequestDocuments.requireAcceptable(
                file.getOriginalFilename(), file.getContentType(), file.getSize()));
        List<Attachment> stored = attachmentService.uploadAttachments(
                files, LeaveRequestDocuments.ownerOf(requestId), LeaveRequestDocuments.folderFor(requestId));
        return attachmentService.getAttachments(stored.stream().map(Attachment::getId).toList());
    }

    /**
     * Step one of the direct-to-storage path: a short-lived upload URL per declared file.
     *
     * @throws InvalidRequestException if the request is not a draft, a file is not a PDF, JPEG
     *     or PNG within the size limit, or one is declared twice or already attached
     */
    @Transactional(readOnly = true)
    public List<PresignedUpload> presign(Long requestId, List<UploadRequest> uploads) {
        requireOpenForDocuments(load(requestId));
        if (uploads != null) {
            uploads.forEach(file -> LeaveRequestDocuments.requireAcceptable(
                    file.filename(), file.contentType(), file.fileSize()));
        }
        return attachmentService.presignUploads(
                uploads, LeaveRequestDocuments.ownerOf(requestId), LeaveRequestDocuments.folderFor(requestId));
    }

    /**
     * Step two: records the files once each is in storage.
     *
     * <p>Every key must sit under this request's folder. Without that check a caller could
     * register a key presigned for somebody else's request, or for another module entirely, and
     * have a file they never uploaded counted as their certificate.
     *
     * <p>The type and size recorded, and held to the limits, are the stored object's own. What the
     * caller declared at presign does not bind the upload: the URL accepts a body of any length.
     *
     * @throws InvalidRequestException if the request is not a draft, a key was not presigned for
     *     this request, or an object is missing from storage or not a PDF, JPEG or PNG within
     *     the size limit
     */
    @Transactional
    public List<AttachmentDto> register(Long requestId, List<RegisterUploadRequest> uploads) {
        requireOpenForDocuments(load(requestId));
        List<RegisterUploadRequest> requests = uploads == null ? List.of() : uploads;
        String prefix = LeaveRequestDocuments.folderFor(requestId) + "/";
        List<RegisterUploadRequest> stored = new ArrayList<>();
        for (RegisterUploadRequest upload : requests) {
            String key = upload.key();
            if (key == null || !key.startsWith(prefix) || key.contains("/../")) {
                throw new InvalidRequestException(
                        "Storage key '" + key + "' was not presigned for leave request " + requestId);
            }
            StoredFile object = fileStorageService.describeObject(key)
                    .orElseThrow(() -> new InvalidRequestException("No uploaded object was found in storage for key '"
                            + key + "'; the upload may not have completed"));
            LeaveRequestDocuments.requireAcceptable(upload.filename(), object.contentType(), object.size());
            stored.add(new RegisterUploadRequest(key, upload.filename(), object.contentType(), object.size()));
        }
        List<Attachment> registered = attachmentService.registerUploads(
                stored, LeaveRequestDocuments.ownerOf(requestId), LeaveRequestDocuments.folderFor(requestId));
        return attachmentService.getAttachments(registered.stream().map(Attachment::getId).toList());
    }

    /**
     * Removes one document from a draft request, file included.
     *
     * @throws InvalidRequestException if the request is not a draft
     * @throws ResourceNotFoundException if the attachment is not filed against this request
     */
    @Transactional
    public void delete(Long requestId, Long attachmentId) {
        requireOpenForDocuments(load(requestId));
        attachmentService.deleteAttachmentOf(LeaveRequestDocuments.ownerOf(requestId), attachmentId);
    }

    /** How many documents are filed against the request; the caller has already checked it may read it. */
    @Transactional(readOnly = true)
    public int count(LeaveRequest request) {
        return (int) attachmentService.countAttachments(LeaveRequestDocuments.ENTITY_TYPE, request.getId());
    }

    /**
     * Refuses to submit a request that needs a document and has none attached.
     *
     * @throws InvalidRequestException naming the document the policy asks for
     */
    @Transactional(readOnly = true)
    public void requireDocumentsToSubmit(LeaveRequest request) {
        if (LeaveRequestDocuments.isRequired(request)
                && attachmentService.countAttachments(LeaveRequestDocuments.ENTITY_TYPE, request.getId()) == 0) {
            throw new InvalidRequestException(LeaveRequestDocuments.missingDocumentMessage(request.getLeavePolicy())
                    + " Attach it to the draft before submitting.");
        }
    }

    /**
     * Refuses to create and submit in one call a leave that needs a document: it has no id until
     * it is saved, so nothing can have been attached to it yet.
     *
     * @throws InvalidRequestException telling the caller to save a draft first
     */
    public void requireNoDocumentsToSubmitImmediately(LeavePolicy policy, LeaveRequestCreationDto dto) {
        if (Boolean.TRUE.equals(dto.submitImmediately())
                && LeaveRequestDocuments.isRequired(policy, dto.startDate(), dto.startHalfDayType(),
                        dto.endDate(), dto.endHalfDayType())) {
            throw new InvalidRequestException(LeaveRequestDocuments.missingDocumentMessage(policy)
                    + " Save the leave as a draft (submitImmediately false), attach the document to it, then submit it.");
        }
    }

    private LeaveRequest load(Long requestId) {
        return requestRepository.findByIdAndOrganization_Id(requestId, TenantContext.getCurrentOrgId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Leave request with ID " + requestId + " was not found in this organization"));
    }

    private void requireOpenForDocuments(LeaveRequest request) {
        if (!leaveAccess.allowsFor(AccessPermission.EDIT, request.getEmployee().getId())) {
            throw new AccessDeniedException(
                    "Documents can only be attached to your own leave, unless your role reaches other "
                            + "employees' leave");
        }
        if (request.getStatus() != LeaveStatus.DRAFT) {
            throw new InvalidRequestException("Documents can only be added to or removed from a draft leave request; "
                    + "request " + request.getId() + " is " + request.getStatus());
        }
    }
}
