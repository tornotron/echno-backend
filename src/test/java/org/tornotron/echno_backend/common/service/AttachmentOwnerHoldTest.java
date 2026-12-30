package org.tornotron.echno_backend.common.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.clientremark.ClientRemarkItemType;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import org.tornotron.echno_backend.common.dto.AttachmentDocumentMetadataDto;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.exception.InvalidRequestException;
import org.tornotron.echno_backend.common.mapper.AttachmentMapper;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.issue.Issue;
import org.tornotron.echno_backend.issue.IssueRepository;
import org.tornotron.echno_backend.modules.inspections.InspectionEvidence;
import org.tornotron.echno_backend.modules.workprogress.billing.domain.ContractBillDocument;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.task.Task;
import org.tornotron.echno_backend.task.TaskRepository;
import org.tornotron.echno_backend.user.UserRepository;

/**
 * A change to a file through the generic attachment endpoints is a change to the record the file is
 * on, so it is held while that record has an open client remark: a task's file, a file on an issue
 * raised against a task, an inspection's evidence, a bill's document.
 */
class AttachmentOwnerHoldTest {

    private final AttachmentRepository repository = mock(AttachmentRepository.class);
    private final ClientRemarkGate gate = mock(ClientRemarkGate.class);
    private final AttachmentMapper mapper = mock(AttachmentMapper.class);
    private AttachmentService service;

    @BeforeEach
    void actAsOrgSeven() {
        TenantContext.setCurrentOrgId(7L);
        service = new AttachmentService(repository, mock(FileStorageService.class), mock(ProjectRepository.class),
                mock(TaskRepository.class), mock(IssueRepository.class), mock(UserRepository.class),
                mock(AttendanceRepository.class), mock(TenantEntityHelper.class), mapper, gate);
        when(repository.save(any(Attachment.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void stopActing() {
        TenantContext.clear();
    }

    @Test
    void theTypesNamedHereAreTheModulesOwn() {
        assertThat(AttachmentService.INSPECTION_EVIDENCE).isEqualTo(InspectionEvidence.ENTITY_TYPE);
        assertThat(AttachmentService.CONTRACT_BILL_DOCUMENT).isEqualTo(ContractBillDocument.ENTITY_TYPE);
    }

    @Test
    void sharingATaskFileIsHeldWithTheTask() {
        file(taskFile(9L));
        refuse(ClientRemarkItemType.TASK, 9L);

        assertThatThrownBy(() -> service.setSharedWithClient(88L, true)).isInstanceOf(Held.class);
        verify(repository, never()).save(any(Attachment.class));
    }

    @Test
    void describingAFileOnAnIssueIsHeldWithTheIssuesTask() {
        Attachment attachment = new Attachment();
        attachment.setId(88L);
        Issue issue = new Issue();
        issue.setTask(task(9L));
        attachment.setIssue(issue);
        file(attachment);
        refuse(ClientRemarkItemType.TASK, 9L);

        assertThatThrownBy(() -> service.updateDocumentMetadata(88L,
                new AttachmentDocumentMetadataDto(null, null, null))).isInstanceOf(Held.class);
    }

    @Test
    void sharingAnInspectionsEvidenceOrABillsDocumentIsHeldWithItsRecord() {
        UUID inspection = UUID.randomUUID();
        UUID bill = UUID.randomUUID();
        file(uuidFile(InspectionEvidence.ENTITY_TYPE, inspection));
        service.setSharedWithClient(88L, true);
        verify(gate).requireNoOpenRemark(ClientRemarkItemType.INSPECTION, inspection);

        file(uuidFile(ContractBillDocument.ENTITY_TYPE, bill));
        service.setSharedWithClient(88L, true);
        verify(gate).requireNoOpenRemark(ClientRemarkItemType.BILL, bill);
    }

    @Test
    void theGenericDeleteIsHeldWithTheTaskAndRefusesARecordsOwnFiles() {
        file(taskFile(9L));
        refuse(ClientRemarkItemType.TASK, 9L);
        assertThatThrownBy(() -> service.deleteAttachment(88L)).isInstanceOf(Held.class);

        file(uuidFile(InspectionEvidence.ENTITY_TYPE, UUID.randomUUID()));
        assertThatThrownBy(() -> service.deleteAttachment(88L)).isInstanceOf(InvalidRequestException.class);

        verify(repository, never()).delete(any(Attachment.class));
    }

    private void file(Attachment attachment) {
        when(repository.findByIdAndOrganization_Id(88L, 7L)).thenReturn(Optional.of(attachment));
    }

    private void refuse(ClientRemarkItemType type, Object id) {
        doThrow(new Held()).when(gate).requireNoOpenRemark(type, id);
    }

    private static Attachment taskFile(Long taskId) {
        Attachment attachment = new Attachment();
        attachment.setId(88L);
        attachment.setEntityType("TASK_ATTACHMENTS");
        attachment.setEntityId(taskId);
        attachment.setTask(task(taskId));
        return attachment;
    }

    private static Attachment uuidFile(String type, UUID owner) {
        Attachment attachment = new Attachment();
        attachment.setId(88L);
        attachment.setEntityType(type);
        attachment.setEntityUuid(owner);
        return attachment;
    }

    private static Task task(Long id) {
        Task task = new Task();
        task.setId(id);
        return task;
    }

    private static final class Held extends RuntimeException {
    }
}
