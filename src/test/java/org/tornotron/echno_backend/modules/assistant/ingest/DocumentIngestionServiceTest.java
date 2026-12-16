package org.tornotron.echno_backend.modules.assistant.ingest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.llm.FakeLlmClient;
import org.tornotron.echno_backend.modules.assistant.llm.LlmUnavailableException;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.project.ProjectService;
import org.tornotron.echno_backend.project.dto.ProjectDto;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentIngestionServiceTest {

    @Mock
    private AttachmentService attachmentService;
    @Mock
    private ProjectService projectService;
    @Mock
    private FileStorageService fileStorageService;
    @Mock
    private AssistantDocumentUnitRepository unitRepository;
    @Mock
    private DocumentIngestionJob ingestionJob;

    private FakeLlmClient llmClient;
    private DocumentIngestionService service;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(1L);
        llmClient = new FakeLlmClient();
        AssistantProperties props = new AssistantProperties();
        service = new DocumentIngestionService(
                attachmentService,
                projectService,
                fileStorageService,
                new DocumentExtractor(),
                new Chunker(props),
                llmClient,
                unitRepository,
                ingestionJob,
                props);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void failsIngestWhenEmbeddingsReturnsFewerVectorsThanChunks() {
        stubValidAttachmentAndProject(10L, 42L, "First paragraph of project spec.\n\nSecond paragraph.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L)).thenReturn(Map.of());
        // Force a short response (0 vectors for >=1 chunks).
        llmClient.whenEmbeddingBatch(List.of());

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("returned 0 vectors");

        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void failsIngestWhenEmbeddingHasWrongDimension() {
        String text = "Only one paragraph of project spec.";
        stubValidAttachmentAndProject(10L, 42L, text);
        when(ingestionJob.loadExistingEmbeddings(1L, 10L)).thenReturn(Map.of());
        // Return a 3-element vector instead of EMBEDDING_DIMENSION (1024).
        llmClient.whenEmbeddingBatch(List.of(new float[]{1.0f, 2.0f, 3.0f}));

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("expected 1024");

        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void rejectsAttachmentThatDoesNotBelongToGivenProject() {
        AttachmentDto attachment = new AttachmentDto();
        attachment.setId(99L);
        attachment.setFileName("employee-id.pdf");
        attachment.setContentType("text/plain");
        attachment.setUrl("https://cdn.echno.internal/org-1/employee/id.txt");

        ProjectDto project = new ProjectDto();
        project.setId(42L);
        project.setAttachments(List.of());

        when(attachmentService.getAttachments(List.of(99L))).thenReturn(List.of(attachment));
        when(projectService.getAProject(42L)).thenReturn(project);
        when(attachmentService.getAttachments("PROJECT", 42L)).thenReturn(List.of());

        assertThatThrownBy(() -> service.ingest(99L, 42L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong to project 42");

        verify(fileStorageService, never()).readObject(anyString(), anyLong());
        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    private void stubValidAttachmentAndProject(Long attachmentId, Long projectId, String content) {
        AttachmentDto attachment = new AttachmentDto();
        attachment.setId(attachmentId);
        attachment.setUrl("https://cdn.echno.internal/org-1/docs/spec.txt");
        attachment.setFileName("spec.txt");
        attachment.setContentType("text/plain");

        ProjectDto project = new ProjectDto();
        project.setId(projectId);
        project.setAttachments(List.of(attachment));

        when(attachmentService.getAttachments(List.of(attachmentId))).thenReturn(List.of(attachment));
        when(projectService.getAProject(projectId)).thenReturn(project);
        when(fileStorageService.keyForStoredReference(anyString())).thenReturn(Optional.of("org-1/docs/spec.txt"));
        when(fileStorageService.readObject("org-1/docs/spec.txt", 50_000_000L))
                .thenReturn(Optional.of(new FileStorageService.StoredObject(
                        "org-1/docs/spec.txt", "text/plain", content.getBytes(StandardCharsets.UTF_8))));
    }
}
