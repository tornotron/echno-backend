package org.tornotron.echno_backend.modules.assistant.ingest;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.DocumentsAccess;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.dto.IngestStatusDto;
import org.tornotron.echno_backend.modules.assistant.ingest.DocumentIngestionJob.AttachmentMeta;
import org.tornotron.echno_backend.modules.assistant.llm.FakeLlmClient;
import org.tornotron.echno_backend.modules.assistant.llm.LlmUnavailableException;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.modules.assistant.service.QueryLogService;
import org.tornotron.echno_backend.project.ProjectService;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.user.UserContextService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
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
    @Mock
    private QueryLogService queryLogService;
    @Mock
    private CallerAccess callerAccess;
    @Mock
    private UserContextService userContext;

    private FakeLlmClient llmClient;
    private AssistantProperties props;
    private DocumentIngestionService service;

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentOrgId(1L);
        llmClient = new FakeLlmClient();
        props = new AssistantProperties();
        props.getEmbeddings().setModel("bge-m3");
        lenient().when(userContext.getCurrentUserId()).thenReturn(77L);
        lenient().when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(ProjectReach.all());
        service = new DocumentIngestionService(
                attachmentService,
                projectService,
                fileStorageService,
                new DocumentExtractor(),
                new Chunker(props),
                llmClient,
                unitRepository,
                ingestionJob,
                queryLogService,
                props,
                callerAccess,
                userContext);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void refusesNullProjectId() {
        assertThatThrownBy(() -> service.ingest(10L, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("projectId is required");

        verify(attachmentService, never()).getAttachments(any());
        verify(fileStorageService, never()).readObject(anyString(), anyLong());
    }

    @Test
    void failsIngestWhenStorageKeyIsMissingWithoutFallingBackToFileName() {
        AttachmentDto dto = attachmentDto(10L, "secret.txt");
        AttachmentMeta meta = new AttachmentMeta(10L, "", "text/plain", "secret.txt", "PROJECT", 42L, 42L, false);
        ProjectDto project = projectDto(42L, List.of(dto));

        when(attachmentService.getAttachments(List.of(10L))).thenReturn(List.of(dto));
        when(ingestionJob.loadAttachment(1L, 10L)).thenReturn(Optional.of(meta));
        when(projectService.getAProject(42L)).thenReturn(project);

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no server-set storage key");

        verify(fileStorageService, never()).readObject(anyString(), anyLong());
    }

    @Test
    void failsIngestWhenEmbeddingsReturnsFewerVectorsThanChunks() {
        stubValidAttachmentAndProject(10L, 42L, "First paragraph of project spec.\n\nSecond paragraph.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        llmClient.whenEmbeddingBatch(List.of());

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("returned 0 vectors");

        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void failsIngestWhenEmbeddingHasWrongDimension() {
        stubValidAttachmentAndProject(10L, 42L, "Only one paragraph of project spec.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        llmClient.whenEmbeddingBatch(List.of(new float[]{1.0f, 2.0f, 3.0f}));

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("expected 1024");

        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void rejectsAttachmentThatDoesNotBelongToGivenProject() {
        AttachmentDto dto = attachmentDto(99L, "employee-id.txt");
        AttachmentMeta meta = new AttachmentMeta(99L, "org-1/user/id.txt", "text/plain", "employee-id.txt", "USER", 5L, null, false);
        ProjectDto project = projectDto(42L, List.of());

        when(attachmentService.getAttachments(List.of(99L))).thenReturn(List.of(dto));
        when(ingestionJob.loadAttachment(1L, 99L)).thenReturn(Optional.of(meta));
        when(projectService.getAProject(42L)).thenReturn(project);

        assertThatThrownBy(() -> service.ingest(99L, 42L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not belong to project 42");

        verify(fileStorageService, never()).readObject(anyString(), anyLong());
        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void embedsOutsideAnyDatabaseTransactionAndRecordsTokenUsage() {
        stubValidAttachmentAndProject(10L, 42L, "Concrete grade M35 is specified for pile foundations.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        when(queryLogService.tokensUsedToday()).thenReturn(0L);
        when(ingestionJob.replaceUnits(anyLong(), anyLong(), anyLong(), any(), anyMap(), anyString(), anyInt()))
                .thenReturn(new IngestStatusDto(10L, "COMPLETED", 1, "ok"));

        llmClient.beforeEmbed(() ->
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse());

        IngestStatusDto res = service.ingest(10L, 42L);
        assertThat(res.status()).isEqualTo("COMPLETED");
        assertThat(llmClient.embedCallCount()).isEqualTo(1);
        ArgumentCaptor<QueryLogService.Entry> captor = ArgumentCaptor.forClass(QueryLogService.Entry.class);
        verify(queryLogService).record(captor.capture());
        assertThat(captor.getValue().userId()).isEqualTo(77L);
    }

    @Test
    void refusesUnsharedProjectAttachmentForClientCaller() {
        AttachmentDto dto = attachmentDto(10L, "internal.txt");
        AttachmentMeta meta = new AttachmentMeta(10L, "org-1/docs/internal.txt", "text/plain", "internal.txt", "PROJECT", 42L, 42L, false);
        ProjectDto project = projectDto(42L, List.of());
        when(attachmentService.getAttachments(List.of(10L))).thenReturn(List.of(dto));
        when(ingestionJob.loadAttachment(1L, 10L)).thenReturn(Optional.of(meta));
        when(projectService.getAProject(42L)).thenReturn(project);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(new ProjectReach(false, Set.of(42L)));

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("do not have access");

        verify(fileStorageService, never()).readObject(anyString(), anyLong());
        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void allowsSharedProjectAttachmentForClientCaller() {
        AttachmentDto dto = attachmentDto(10L, "shared.txt");
        AttachmentMeta meta = new AttachmentMeta(10L, "org-1/docs/shared.txt", "text/plain", "shared.txt", "PROJECT", 42L, 42L, true);
        ProjectDto project = projectDto(42L, List.of(dto));
        when(attachmentService.getAttachments(List.of(10L))).thenReturn(List.of(dto));
        when(ingestionJob.loadAttachment(1L, 10L)).thenReturn(Optional.of(meta));
        when(projectService.getAProject(42L)).thenReturn(project);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(new ProjectReach(false, Set.of(42L)));
        when(fileStorageService.readObject("org-1/docs/shared.txt", 50_000_000L))
                .thenReturn(Optional.of(new FileStorageService.StoredObject(
                        "org-1/docs/shared.txt", "text/plain", "Shared project spec.".getBytes(StandardCharsets.UTF_8))));
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        when(queryLogService.tokensUsedToday()).thenReturn(0L);
        when(ingestionJob.replaceUnits(anyLong(), anyLong(), anyLong(), any(), anyMap(), anyString(), anyInt()))
                .thenReturn(new IngestStatusDto(10L, "COMPLETED", 1, "ok"));

        assertThat(service.ingest(10L, 42L).status()).isEqualTo("COMPLETED");
    }

    @Test
    void embedsDuplicateChunksOnlyOnce() {
        props.getIngest().setTargetChunkSize(25);
        props.getIngest().setChunkOverlap(0);
        String repeated = "Repeated line one.\n\nRepeated line one.\n\n";
        stubValidAttachmentAndProject(10L, 42L, repeated);
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        when(queryLogService.tokensUsedToday()).thenReturn(0L);
        props.getEmbeddings().setBatchSize(1);
        when(ingestionJob.replaceUnits(anyLong(), anyLong(), anyLong(), any(), anyMap(), anyString(), anyInt()))
                .thenReturn(new IngestStatusDto(10L, "COMPLETED", 2, "ok"));

        assertThat(service.ingest(10L, 42L).status()).isEqualTo("COMPLETED");
        assertThat(llmClient.embedCallCount()).isEqualTo(1);
    }

    @Test
    void preservesOutcomeAndPrimaryExceptionWhenUsageLoggingFails() {
        stubValidAttachmentAndProject(10L, 42L, "Concrete grade M35 is specified.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        when(queryLogService.tokensUsedToday()).thenReturn(0L);
        when(ingestionJob.replaceUnits(anyLong(), anyLong(), anyLong(), any(), anyMap(), anyString(), anyInt()))
                .thenReturn(new IngestStatusDto(10L, "COMPLETED", 1, "ok"));
        doThrow(new RuntimeException("query log unavailable")).when(queryLogService).record(any());

        // Successful ingest must still return COMPLETED.
        assertThat(service.ingest(10L, 42L).status()).isEqualTo("COMPLETED");

        // Primary embedding failure must not be masked by the usage-logging failure.
        llmClient.failWith(new LlmUnavailableException("bad vector", 55));
        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("bad vector");
    }

    @Test
    void skipsEmbedCallWhenAllChunkHashesAlreadyExist() {
        String content = "Unchanged project specification text.";
        stubValidAttachmentAndProject(10L, 42L, content);
        List<DocChunk> expected = new Chunker(props).chunk(new DocumentExtractor()
                .extract(content.getBytes(StandardCharsets.UTF_8), "text/plain", "spec.txt"));
        float[] cached = FakeLlmClient.deterministicVector(expected.get(0).content(), 1024);
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of(expected.get(0).contentHash(), cached));
        when(ingestionJob.replaceUnits(anyLong(), anyLong(), anyLong(), any(), anyMap(), anyString(), anyInt()))
                .thenReturn(new IngestStatusDto(10L, "COMPLETED", 1, "ok"));

        service.ingest(10L, 42L);
        assertThat(llmClient.embedCallCount()).isEqualTo(0);
    }

    @Test
    void recordsReportedTokensEvenWhenEmbeddingsValidationFails() {
        stubValidAttachmentAndProject(10L, 42L, "Concrete grade M35 is specified.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        when(queryLogService.tokensUsedToday()).thenReturn(0L);
        llmClient.failWith(new LlmUnavailableException("bad vector", 55));

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessageContaining("bad vector");

        ArgumentCaptor<QueryLogService.Entry> captor = ArgumentCaptor.forClass(QueryLogService.Entry.class);
        verify(queryLogService).record(captor.capture());
        assertThat(captor.getValue().embeddingTokens()).isEqualTo(55);
    }

    @Test
    void stopsBeforeEmbeddingBatchWhenOrgDailyTokenCapIsReached() {
        props.getLimits().setOrgDailyTokenCap(100L);
        stubValidAttachmentAndProject(10L, 42L, "Concrete grade M35 is specified.");
        when(ingestionJob.loadExistingEmbeddings(1L, 10L, "bge-m3")).thenReturn(Map.of());
        when(queryLogService.tokensUsedToday()).thenReturn(100L);

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("token limit reached");

        assertThat(llmClient.embedCallCount()).isEqualTo(0);
        verify(ingestionJob, never()).replaceUnits(anyLong(), anyLong(), any(), any(), anyMap(), anyString(), anyInt());
    }

    @Test
    void rejectsDocumentExceedingMaxChunksPerDocument() {
        props.getIngest().setTargetChunkSize(20);
        props.getIngest().setChunkOverlap(0);
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < DocumentIngestionService.MAX_CHUNKS_PER_DOCUMENT + 20; i++) {
            huge.append("Paragraph ").append(i).append(" text.\n\n");
        }
        stubValidAttachmentAndProject(10L, 42L, huge.toString());

        assertThatThrownBy(() -> service.ingest(10L, 42L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maximum allowed chunks");

        assertThat(llmClient.embedCallCount()).isEqualTo(0);
    }

    @Test
    void statusThrowsNotFoundWhenAttachmentIsMissingOrInaccessible() {
        when(attachmentService.getAttachments(List.of(404L))).thenReturn(List.of());

        assertThatThrownBy(() -> service.status(404L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(unitRepository, never()).countByAttachmentId(anyLong());
    }

    private void stubValidAttachmentAndProject(Long attachmentId, Long projectId, String content) {
        AttachmentDto dto = attachmentDto(attachmentId, "spec.txt");
        AttachmentMeta meta = new AttachmentMeta(attachmentId, "org-1/docs/spec.txt", "text/plain", "spec.txt", "PROJECT", projectId, projectId, false);
        ProjectDto project = projectDto(projectId, List.of(dto));

        when(attachmentService.getAttachments(List.of(attachmentId))).thenReturn(List.of(dto));
        when(ingestionJob.loadAttachment(1L, attachmentId)).thenReturn(Optional.of(meta));
        when(projectService.getAProject(projectId)).thenReturn(project);
        when(fileStorageService.readObject("org-1/docs/spec.txt", 50_000_000L))
                .thenReturn(Optional.of(new FileStorageService.StoredObject(
                        "org-1/docs/spec.txt", "text/plain", content.getBytes(StandardCharsets.UTF_8))));
    }

    private static AttachmentDto attachmentDto(Long id, String fileName) {
        AttachmentDto dto = new AttachmentDto();
        dto.setId(id);
        dto.setUrl("https://cdn.echno.internal/org-1/docs/" + fileName);
        dto.setFileName(fileName);
        dto.setContentType("text/plain");
        return dto;
    }

    private static ProjectDto projectDto(Long id, List<AttachmentDto> attachments) {
        ProjectDto dto = new ProjectDto();
        dto.setId(id);
        dto.setAttachments(attachments);
        return dto;
    }
}
