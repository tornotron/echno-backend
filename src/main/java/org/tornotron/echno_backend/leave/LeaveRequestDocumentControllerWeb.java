package org.tornotron.echno_backend.leave;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.tornotron.echno_backend.common.dto.PresignedUpload;
import org.tornotron.echno_backend.common.dto.RegisterUploadRequest;
import org.tornotron.echno_backend.common.dto.UploadRequest;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.pagination.PageQuery;
import org.tornotron.echno_backend.common.pagination.PageResponse;

import java.util.List;

/**
 * A leave request's supporting documents, on the web path. {@link LeaveRequestDocumentController}
 * serves the same handlers on the mobile path.
 *
 * <p>Every handler takes only the request id, so the guards check the leave permission alone and
 * {@link LeaveRequestDocumentService} settles who may act against the request's own employee and
 * approval chain, as the submit endpoint does.
 */
@RestController
@Validated
@RequestMapping("/api/v1/leave-requests/web/request-id/{requestId}/attachments")
@Tag(
        name = "Leave Request Documents (Web)",
        description = "Supporting documents on a leave request, such as a medical certificate. Listed to "
                + "the employee, their approvers and the leave administrators; added and removed by the "
                + "employee or a leave administrator while the request is a draft. A leave whose policy "
                + "requires a document is created as a draft, has the document attached here, then is "
                + "submitted."
)
public class LeaveRequestDocumentControllerWeb {

    private final LeaveRequestDocumentService documentService;

    public LeaveRequestDocumentControllerWeb(LeaveRequestDocumentService documentService) {
        this.documentService = documentService;
    }

    @GetMapping
    @PreAuthorize("@access.can('leave', 'read')")
    @Operation(summary = "List a leave request's documents",
            description = "Returns the documents attached to the request, oldest first, each with a time-limited download URL.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Page of documents returned"),
            @ApiResponse(responseCode = "403", description = "Caller takes no part in this leave request"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id")
    })
    public ResponseEntity<PageResponse<AttachmentDto>> listDocuments(@PathVariable Long requestId,
                                                                     @Valid @ParameterObject PageQuery page) {
        return ResponseEntity.ok(PageResponse.ofList(documentService.list(requestId), page));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(summary = "Upload documents to a draft leave request",
            description = "Uploads one or more files through the API in the attachments part. Each is a PDF, "
                    + "JPEG or PNG of at most 10 MB.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Documents attached"),
            @ApiResponse(responseCode = "400", description = "The request is not a draft, no file was sent, a file is not a PDF, JPEG or PNG of at most 10 MB, or the file is already attached"),
            @ApiResponse(responseCode = "403", description = "Caller may not edit this leave request"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id")
    })
    public ResponseEntity<List<AttachmentDto>> uploadDocuments(
            @PathVariable Long requestId,
            @RequestParam(value = "attachments") List<MultipartFile> attachments) {
        return ResponseEntity.status(HttpStatus.CREATED).body(documentService.upload(requestId, attachments));
    }

    @PostMapping("/presign")
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(summary = "Presign document uploads for a draft leave request",
            description = "Step one of the direct-to-storage path: a short-lived URL to PUT each declared file to. "
                    + "Each is a PDF, JPEG or PNG of at most 10 MB.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Presigned upload URLs returned"),
            @ApiResponse(responseCode = "400", description = "The request is not a draft, a file is not a PDF, JPEG or PNG of at most 10 MB, or a file was declared twice or is already attached"),
            @ApiResponse(responseCode = "403", description = "Caller may not edit this leave request"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id")
    })
    public ResponseEntity<List<PresignedUpload>> presignDocuments(@PathVariable Long requestId,
                                                                  @RequestBody List<UploadRequest> uploads) {
        return ResponseEntity.ok(documentService.presign(requestId, uploads));
    }

    @PostMapping("/register")
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(summary = "Register presigned document uploads for a draft leave request",
            description = "Step two: confirms the keys once each file is in storage. Each key must be one "
                    + "presigned for this request, and the stored file a PDF, JPEG or PNG of at most 10 MB.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Documents registered"),
            @ApiResponse(responseCode = "400", description = "The request is not a draft, a key was not presigned for this request, or a file is missing from storage or not a PDF, JPEG or PNG of at most 10 MB"),
            @ApiResponse(responseCode = "403", description = "Caller may not edit this leave request"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id")
    })
    public ResponseEntity<List<AttachmentDto>> registerDocuments(@PathVariable Long requestId,
                                                                 @RequestBody List<RegisterUploadRequest> uploads) {
        return ResponseEntity.status(HttpStatus.CREATED).body(documentService.register(requestId, uploads));
    }

    @DeleteMapping("/{attachmentId}")
    @PreAuthorize("@access.can('leave', 'edit')")
    @Operation(summary = "Remove a document from a draft leave request",
            description = "Deletes the attachment and its stored file.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Document removed"),
            @ApiResponse(responseCode = "400", description = "The request is not a draft"),
            @ApiResponse(responseCode = "403", description = "Caller may not edit this leave request"),
            @ApiResponse(responseCode = "404", description = "No leave request with the given id, or the attachment is not on it")
    })
    public ResponseEntity<Void> deleteDocument(@PathVariable Long requestId, @PathVariable Long attachmentId) {
        documentService.delete(requestId, attachmentId);
        return ResponseEntity.noContent().build();
    }
}
