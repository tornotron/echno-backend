package org.tornotron.echno_backend.common.controller;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.tornotron.echno_backend.attendance.AttendanceRepository;
import org.tornotron.echno_backend.clientremark.service.ClientRemarkGate;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.exception.GlobalExceptionHandler;
import org.tornotron.echno_backend.common.mapper.AttachmentMapper;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.multitenancy.TenantEntityHelper;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.ClientDocuments;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.issue.IssueRepository;
import org.tornotron.echno_backend.project.ProjectRepository;
import org.tornotron.echno_backend.task.TaskRepository;
import org.tornotron.echno_backend.user.UserRepository;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The generic attachment endpoints refuse a leave request's documents, by type with a 400 and by id
 * with a 404, on every path they answer. Their guards ask for the {@code documents} permission
 * alone, which every employee holds, so nothing else would stop a colleague reading a medical
 * certificate or sharing it with a client.
 */
class GenericAttachmentApiRefusesLeaveDocumentsTest {

    private static final Long ORG = 100L;
    private static final Long CERTIFICATE = 5L;
    private static final String WEB = "/api/v1/attachment/web";

    private final AttachmentRepository repository = mock(AttachmentRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final ClientDocuments clientDocuments = mock(ClientDocuments.class);
    private final Attachment certificate = new Attachment();
    private MockMvc mvc;

    @BeforeEach
    void aCertificateOnFile() {
        TenantContext.setCurrentOrgId(ORG);
        certificate.setId(CERTIFICATE);
        certificate.setEntityType(AttachmentService.LEAVE_REQUEST_ENTITY_TYPE);
        certificate.setEntityId(42L);
        when(repository.findByIdAndOrganization_Id(CERTIFICATE, ORG)).thenReturn(Optional.of(certificate));
        when(repository.findById(CERTIFICATE)).thenReturn(Optional.of(certificate));
        AttachmentService service = new AttachmentService(repository, storage, mock(ProjectRepository.class),
                mock(TaskRepository.class), mock(IssueRepository.class), mock(UserRepository.class),
                mock(AttendanceRepository.class), mock(TenantEntityHelper.class), mock(AttachmentMapper.class),
                mock(ClientRemarkGate.class));
        mvc = MockMvcBuilders.standaloneSetup(new AttachmentControllerWeb(service, storage, clientDocuments))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"entity-id/42/entity-type/LEAVE_REQUEST", "entityId/42/entityType/LEAVE_REQUEST",
            "entity-id/42/entity-type/leave_request"})
    void byTypeEveryEndpointAnswers400(String record) throws Exception {
        mvc.perform(get(WEB + "/" + record)).andExpect(status().isBadRequest());
        mvc.perform(multipart(WEB + "/" + record)
                        .file(new MockMultipartFile("attachments", "note.pdf", "application/pdf", new byte[] {1})))
                .andExpect(status().isBadRequest());
        mvc.perform(post(WEB + "/presign/" + record).contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"filename\":\"note.pdf\",\"contentType\":\"application/pdf\",\"fileSize\":3}]"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(WEB + "/register/" + record).contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"key\":\"leave/requests/42/x\",\"filename\":\"note.pdf\","
                                + "\"contentType\":\"application/pdf\",\"fileSize\":3}]"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(clientDocuments, storage);
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"attachment-id", "attachmentId"})
    void aCertificateCannotBeSharedWithTheClient(String segment) throws Exception {
        mvc.perform(patch(WEB + "/" + segment + "/5/sharing").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sharedWithClient\":true}"))
                .andExpect(status().isNotFound());

        assertThat(certificate.isSharedWithClient()).isFalse();
        verify(repository, never()).save(any());
    }

    @Test
    void aCertificateCannotBeAnnotatedOrDeletedById() throws Exception {
        mvc.perform(patch(WEB + "/attachment-id/5/document").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        mvc.perform(delete(WEB + "/attachment-id/5")).andExpect(status().isNotFound());

        verify(repository, never()).save(any());
        verify(repository, never()).delete(any(Attachment.class));
    }
}
