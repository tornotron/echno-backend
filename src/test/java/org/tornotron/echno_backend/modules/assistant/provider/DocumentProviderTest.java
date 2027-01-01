package org.tornotron.echno_backend.modules.assistant.provider;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.DocumentsAccess;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.api.EvidenceUnit;
import org.tornotron.echno_backend.modules.assistant.api.ProviderDescriptor;
import org.tornotron.echno_backend.modules.assistant.api.ProviderResult;
import org.tornotron.echno_backend.modules.assistant.api.Question;
import org.tornotron.echno_backend.modules.assistant.api.Scope;
import org.tornotron.echno_backend.modules.assistant.api.Subject;
import org.tornotron.echno_backend.modules.assistant.llm.AssistantLlmClient;
import org.tornotron.echno_backend.modules.assistant.llm.EmbeddingResponse;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository.NearestChunk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentProviderTest {

    private final AssistantDocumentUnitRepository unitRepository = mock(AssistantDocumentUnitRepository.class);
    private final AssistantLlmClient llmClient = mock(AssistantLlmClient.class);
    private final AssistantProperties properties = new AssistantProperties();
    private final CallerAccess callerAccess = mock(CallerAccess.class);
    private final DocumentProvider provider = new DocumentProvider(
            unitRepository, llmClient, properties, callerAccess);

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private record TestNearestChunk(
            UUID id,
            Long attachmentId,
            Integer pageNo,
            Integer charStart,
            Integer charEnd,
            String content,
            Double distance
    ) implements NearestChunk {
        @Override public UUID getId() { return id; }
        @Override public Long getAttachmentId() { return attachmentId; }
        @Override public Integer getPageNo() { return pageNo; }
        @Override public Integer getCharStart() { return charStart; }
        @Override public Integer getCharEnd() { return charEnd; }
        @Override public String getContent() { return content; }
        @Override public Double getDistance() { return distance; }
    }

    @Test
    @DisplayName("Descriptor accurately declares subjects, capabilities, and fields")
    void describesItself() {
        ProviderDescriptor descriptor = provider.describe();

        assertThat(descriptor.id()).isEqualTo("document");
        assertThat(descriptor.subjects()).containsExactly(Subject.DOCUMENT);
        assertThat(descriptor.needsPeriod()).isFalse();
        assertThat(descriptor.carriesPersonalData()).isFalse();
        assertThat(descriptor.fields()).extracting("name")
                .containsExactly("content", "attachmentId", "pageNo", "charStart", "charEnd", "distance");
    }

    @Test
    @DisplayName("Unavailable result returned when projectId is missing in scope")
    void unavailableWhenProjectIdMissing() {
        ProviderResult result = provider.retrieve(new Question("What is the slab depth?"),
                new Scope(null, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Unavailable.class);
        assertThat(((ProviderResult.Unavailable) result).reason()).contains("project is required");
    }

    @Test
    @DisplayName("Filters chunks exceeding distance threshold and formats matching evidence")
    void filtersExceedingDistanceAndFormatsEvidence() {
        TenantContext.setCurrentOrgId(1L);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(ProjectReach.all());
        properties.getRetrieval().setDocumentMaxDistance(0.35);

        UUID closeId = UUID.randomUUID();
        UUID farId = UUID.randomUUID();
        when(llmClient.embedWithUsage(anyList()))
                .thenReturn(new EmbeddingResponse(List.of(new float[]{0.1f, 0.2f}), 14));
        when(unitRepository.nearest(any(), eq(1L), eq(List.of(42L)), anyInt()))
                .thenReturn(List.of(
                        new TestNearestChunk(closeId, 10L, 2, 10, 80, "Slab thickness is 150mm.", 0.20),
                        new TestNearestChunk(farId, 10L, 3, 0, 50, "Unrelated note.", 0.80)
                ));

        ProviderResult result = provider.retrieve(
                new Question("What is the slab thickness?"),
                new Scope(42L, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        assertThat(result.embeddingTokens()).isEqualTo(14);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        assertThat(units).hasSize(1);
        assertThat(units.get(0).id()).isEqualTo("doc:" + closeId);
        assertThat(units.get(0).values()).containsEntry("content", "Slab thickness is 150mm.");
        verify(unitRepository, never()).nearestShared(any(), any(), any(), anyInt());
    }

    @Test
    @DisplayName("Restricted caller queries nearestShared so visibility applies before LIMIT k")
    void queriesSharedChunksBeforeLimitForRestrictedCaller() {
        TenantContext.setCurrentOrgId(1L);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(new ProjectReach(false, Set.of(42L)));
        properties.getRetrieval().setDocumentK(8);

        when(llmClient.embedWithUsage(anyList()))
                .thenReturn(new EmbeddingResponse(List.of(new float[]{0.1f, 0.2f}), 9));
        when(unitRepository.nearestShared(any(), eq(1L), eq(List.of(42L)), eq(8)))
                .thenReturn(List.of(
                        new TestNearestChunk(UUID.randomUUID(), 10L, 1, 0, 40, "Shared spec.", 0.15)
                ));

        ProviderResult result = provider.retrieve(
                new Question("What does the spec say?"),
                new Scope(42L, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Evidence.class);
        assertThat(result.embeddingTokens()).isEqualTo(9);
        List<EvidenceUnit> units = ((ProviderResult.Evidence) result).units();
        assertThat(units).hasSize(1);
        assertThat(units.get(0).values()).containsEntry("attachmentId", 10L);
        verify(unitRepository, never()).nearest(any(), any(), any(), anyInt());
        verify(unitRepository).nearestShared(any(), eq(1L), eq(List.of(42L)), eq(8));
    }

    @Test
    @DisplayName("Returns sanitized Unavailable on search failure, preserves embedding tokens, and rethrows AccessDeniedException")
    void sanitizesSearchFailureAndRethrowsAccessDenied() {
        TenantContext.setCurrentOrgId(1L);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(new ProjectReach(false, Set.of(42L)));
        when(llmClient.embedWithUsage(anyList()))
                .thenReturn(new EmbeddingResponse(List.of(new float[]{0.1f, 0.2f}), 17));
        when(unitRepository.nearestShared(any(), eq(1L), eq(List.of(42L)), anyInt()))
                .thenThrow(new AccessDeniedException("denied"))
                .thenThrow(new RuntimeException("secret-sql-detail"));

        Scope scope = new Scope(42L, LocalDate.now(), LocalDate.now(), null);
        assertThatThrownBy(() -> provider.retrieve(new Question("What does the spec say?"), scope))
                .isInstanceOf(AccessDeniedException.class);

        ProviderResult fallback = provider.retrieve(new Question("What does the spec say?"), scope);
        assertThat(fallback).isInstanceOf(ProviderResult.Unavailable.class);
        assertThat(fallback.embeddingTokens()).isEqualTo(17);
        assertThat(((ProviderResult.Unavailable) fallback).reason()).doesNotContain("secret-sql-detail");
    }

    @Test
    @DisplayName("Preserves embedding tokens when search returns no qualifying chunks")
    void preservesEmbeddingTokensOnEmptySearchResult() {
        TenantContext.setCurrentOrgId(1L);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(ProjectReach.all());
        when(llmClient.embedWithUsage(anyList()))
                .thenReturn(new EmbeddingResponse(List.of(new float[]{0.1f, 0.2f}), 12));
        when(unitRepository.nearest(any(), eq(1L), eq(List.of(42L)), anyInt()))
                .thenReturn(List.of());

        ProviderResult result = provider.retrieve(
                new Question("What does the spec say?"),
                new Scope(42L, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Empty.class);
        assertThat(result.embeddingTokens()).isEqualTo(12);
    }

    @Test
    @DisplayName("Returns Empty without querying vectors when caller cannot reach the project")
    void returnsEmptyWhenProjectOutsideDocumentReach() {
        TenantContext.setCurrentOrgId(1L);
        when(callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ))
                .thenReturn(new ProjectReach(false, Set.of(99L)));

        ProviderResult result = provider.retrieve(
                new Question("What does the spec say?"),
                new Scope(42L, LocalDate.now(), LocalDate.now(), null));

        assertThat(result).isInstanceOf(ProviderResult.Empty.class);
        assertThat(result.embeddingTokens()).isZero();
        verify(llmClient, never()).embedWithUsage(anyList());
        verify(unitRepository, never()).nearest(any(), any(), any(), anyInt());
        verify(unitRepository, never()).nearestShared(any(), any(), any(), anyInt());
    }
}
