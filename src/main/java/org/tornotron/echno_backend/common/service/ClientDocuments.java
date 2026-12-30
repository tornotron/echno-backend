package org.tornotron.echno_backend.common.service;

import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.mapper.AttachmentMapper;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;

/**
 * The files a caller may read, for the attachment list. Staff, who read documents across the
 * organization, get every file of the record as before. Anyone else, such as a client or owner, gets
 * only the files shared with the client on a project they reach: one filed on the project itself or
 * on one of its tasks.
 */
@Service
public class ClientDocuments {

    private final AttachmentService attachments;
    private final AttachmentRepository repository;
    private final AttachmentMapper mapper;
    private final CallerAccess access;

    public ClientDocuments(AttachmentService attachments, AttachmentRepository repository, AttachmentMapper mapper,
                           CallerAccess access) {
        this.attachments = attachments;
        this.repository = repository;
        this.mapper = mapper;
        this.access = access;
    }

    /** The files of one record the caller may read, oldest first. */
    @Transactional(readOnly = true)
    public List<AttachmentDto> readable(String entityType, Long entityId) {
        ProjectReach reach = access.projectsReached(DocumentsAccess.AREA, AccessPermission.READ);
        if (reach.everything()) {
            return attachments.getAttachments(entityType, entityId);
        }
        return repository.findByEntityTypeAndEntityIdOrderByIdAsc(entityType, entityId).stream()
                .filter(file -> file.isSharedWithClient() && reach.admits(projectOf(file)))
                .map(mapper::toDto)
                .toList();
    }

    /**
     * Keeps only the files a reader limited to {@code reach} may see on the project {@code projectId}:
     * none when the reach is empty there, otherwise the shared ones. Everything when the reach covers
     * the whole organization.
     */
    public static List<AttachmentDto> visible(List<AttachmentDto> files, Long projectId, ProjectReach reach) {
        if (files == null || reach.everything()) {
            return files;
        }
        if (!reach.admits(projectId)) {
            return List.of();
        }
        return files.stream().filter(file -> Boolean.TRUE.equals(file.sharedWithClient())).toList();
    }

    private static Long projectOf(Attachment file) {
        if (file.getProject() != null) {
            return file.getProject().getId();
        }
        if (file.getTask() != null && file.getTask().getProject() != null) {
            return file.getTask().getProject().getId();
        }
        return null;
    }
}
