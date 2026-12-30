package org.tornotron.echno_backend.modules.assistant.ingest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.DocumentsAccess;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.modules.access.api.AccessPermission;
import org.tornotron.echno_backend.modules.access.api.CallerAccess;
import org.tornotron.echno_backend.modules.access.api.ProjectReach;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.domain.AskOutcome;
import org.tornotron.echno_backend.modules.assistant.domain.AssistantDocumentUnit;
import org.tornotron.echno_backend.modules.assistant.dto.IngestStatusDto;
import org.tornotron.echno_backend.modules.assistant.ingest.DocumentIngestionJob.AttachmentMeta;
import org.tornotron.echno_backend.modules.assistant.llm.AssistantLlmClient;
import org.tornotron.echno_backend.modules.assistant.llm.EmbeddingResponse;
import org.tornotron.echno_backend.modules.assistant.llm.LlmUnavailableException;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.modules.assistant.service.QueryLogService;
import org.tornotron.echno_backend.project.ProjectService;
import org.tornotron.echno_backend.project.dto.ProjectDto;
import org.tornotron.echno_backend.user.UserContextService;

/**
 * Orchestrates the extraction, chunking, embedding, and vector persistence of project documents.
 *
 * <p>Requires a non-null {@code projectId}, verifies attachment existence and project ownership
 * under the caller's tenant, downloads bytes using the attachment's server-set {@code storageKey},
 * extracts text via {@link DocumentExtractor} (PDF and plain text), segments into paragraph-aware
 * chunks via {@link Chunker} (capped at {@link #MAX_CHUNKS_PER_DOCUMENT}), reuses unchanged chunk
 * embeddings via SHA-256 content hashes, checks {@code orgDailyTokenCap} before each embeddings
 * batch and records reported embedding tokens in {@link QueryLogService}, runs all network/model
 * work outside any database transaction, and persists {@link AssistantDocumentUnit} rows in one
 * short transaction through {@link DocumentIngestionJob}.
 */
@Slf4j
@Service
@AssistantModuleEnabled
public class DocumentIngestionService {

    private static final long MAX_DOCUMENT_BYTES = 50_000_000L; // 50 MB
    static final int MAX_CHUNKS_PER_DOCUMENT = 500;

    private final AttachmentService attachmentService;
    private final ProjectService projectService;
    private final FileStorageService fileStorageService;
    private final DocumentExtractor documentExtractor;
    private final Chunker chunker;
    private final AssistantLlmClient llmClient;
    private final AssistantDocumentUnitRepository unitRepository;
    private final DocumentIngestionJob ingestionJob;
    private final QueryLogService queryLogService;
    private final AssistantProperties properties;
    private final CallerAccess callerAccess;
    private final UserContextService userContext;

    public DocumentIngestionService(AttachmentService attachmentService,
                                    ProjectService projectService,
                                    FileStorageService fileStorageService,
                                    DocumentExtractor documentExtractor,
                                    Chunker chunker,
                                    AssistantLlmClient llmClient,
                                    AssistantDocumentUnitRepository unitRepository,
                                    DocumentIngestionJob ingestionJob,
                                    QueryLogService queryLogService,
                                    AssistantProperties properties,
                                    CallerAccess callerAccess,
                                    UserContextService userContext) {
        this.attachmentService = attachmentService;
        this.projectService = projectService;
        this.fileStorageService = fileStorageService;
        this.documentExtractor = documentExtractor;
        this.chunker = chunker;
        this.llmClient = llmClient;
        this.unitRepository = unitRepository;
        this.ingestionJob = ingestionJob;
        this.queryLogService = queryLogService;
        this.properties = properties;
        this.callerAccess = callerAccess;
        this.userContext = userContext;
    }

    /**
     * Ingests a project-owned attachment into the assistant vector index.
     *
     * <p>Runs download, extraction, chunking, and embeddings calls outside any database transaction,
     * then delegates persistence to {@link DocumentIngestionJob} in a single short transaction.
     *
     * @param attachmentId the id of the attachment in the caller's organization
     * @param projectId    the owning project id (required; null is refused)
     * @return status DTO with chunk count
     */
    public IngestStatusDto ingest(Long attachmentId, Long projectId) {
        Long orgId = TenantContext.getCurrentOrgId();
        if (orgId == null) {
            throw new IllegalStateException("Cannot ingest document without an active tenant context");
        }
        if (projectId == null) {
            throw new IllegalArgumentException("A projectId is required to ingest a document.");
        }
        Long userId = currentUserId();

        AttachmentMeta attachment = requireAttachment(orgId, attachmentId);
        verifyProjectOwnership(attachment, projectId);

        byte[] bytes = downloadBytes(attachment);
        ExtractedDocument extracted = documentExtractor.extract(bytes, attachment.contentType(), attachment.fileName());
        List<DocChunk> chunks = chunker.chunk(extracted);

        if (chunks.isEmpty()) {
            log.info("Document {} yielded 0 text chunks during extraction", attachmentId);
            return new IngestStatusDto(attachmentId, "COMPLETED", 0, "Document contained no extractable text.");
        }
        if (chunks.size() > MAX_CHUNKS_PER_DOCUMENT) {
            throw new IllegalArgumentException("Document exceeds maximum allowed chunks ("
                    + MAX_CHUNKS_PER_DOCUMENT + "); got " + chunks.size() + ".");
        }

        String embeddingModel = properties.getEmbeddings().getModel();
        String recordedModel = (embeddingModel == null || embeddingModel.isBlank()) ? "unconfigured" : embeddingModel;
        Map<String, float[]> existingEmbeddingsByHash =
                ingestionJob.loadExistingEmbeddings(orgId, attachmentId, recordedModel);

        List<DocChunk> chunksNeedingEmbed = new ArrayList<>();
        Set<String> queuedHashes = new HashSet<>();
        for (DocChunk chunk : chunks) {
            if (!existingEmbeddingsByHash.containsKey(chunk.contentHash())
                    && queuedHashes.add(chunk.contentHash())) {
                chunksNeedingEmbed.add(chunk);
            }
        }

        Map<String, float[]> embeddingsByHash = new HashMap<>(existingEmbeddingsByHash);
        int batchSize = Math.max(1, properties.getEmbeddings().getBatchSize());
        long cap = properties.getLimits().getOrgDailyTokenCap();
        long startNanos = System.nanoTime();
        int totalEmbeddingTokens = 0;
        boolean succeeded = false;

        try {
            for (int i = 0; i < chunksNeedingEmbed.size(); i += batchSize) {
                if (cap > 0 && queryLogService.tokensUsedToday() + totalEmbeddingTokens >= cap) {
                    throw new IllegalStateException("Daily organization token limit reached before embedding document.");
                }
                int end = Math.min(i + batchSize, chunksNeedingEmbed.size());
                List<DocChunk> batch = chunksNeedingEmbed.subList(i, end);
                List<String> texts = batch.stream().map(DocChunk::content).toList();
                EmbeddingResponse response = llmClient.embedWithUsage(texts);
                if (response != null) {
                    totalEmbeddingTokens += Math.max(0, response.totalTokens());
                }
                if (response == null || response.vectors() == null || response.vectors().size() != batch.size()) {
                    int got = (response == null || response.vectors() == null) ? 0 : response.vectors().size();
                    throw new LlmUnavailableException("Embeddings call returned " + got
                            + " vectors for " + batch.size() + " chunks.");
                }
                for (int j = 0; j < batch.size(); j++) {
                    float[] vec = response.vectors().get(j);
                    if (vec == null || vec.length != AssistantDocumentUnit.EMBEDDING_DIMENSION) {
                        throw new LlmUnavailableException("Embedding vector at index " + j + " had dimension "
                                + (vec == null ? 0 : vec.length) + ", expected "
                                + AssistantDocumentUnit.EMBEDDING_DIMENSION + ".");
                    }
                    embeddingsByHash.put(batch.get(j).contentHash(), vec);
                }
            }

            int reusedCount = chunks.size() - chunksNeedingEmbed.size();
            IngestStatusDto status = ingestionJob.replaceUnits(
                    orgId, attachmentId, projectId, chunks, embeddingsByHash, recordedModel, reusedCount);
            succeeded = true;
            return status;
        } catch (LlmUnavailableException e) {
            totalEmbeddingTokens += Math.max(0, e.getReportedTokens());
            throw e;
        } finally {
            if (totalEmbeddingTokens > 0) {
                try {
                    recordEmbeddingUsage(userId, attachmentId, projectId, recordedModel, totalEmbeddingTokens,
                            (System.nanoTime() - startNanos) / 1_000_000L, succeeded);
                } catch (RuntimeException logEx) {
                    // Never mask a committed ingest result or the primary ingestion failure with a logging error.
                    log.error("Failed to record embedding usage ({} tokens) for attachment {}: {}",
                            totalEmbeddingTokens, attachmentId, logEx.getMessage(), logEx);
                }
            }
        }
    }

    /**
     * Returns ingestion status and chunk count for an attachment in the caller's organization.
     */
    @Transactional(readOnly = true)
    public IngestStatusDto status(Long attachmentId) {
        if (attachmentService.getAttachments(List.of(attachmentId)).isEmpty()) {
            throw new ResourceNotFoundException("Attachment with ID " + attachmentId + " was not found in this organization");
        }
        long count = unitRepository.countByAttachmentId(attachmentId);
        if (count > 0) {
            return new IngestStatusDto(attachmentId, "COMPLETED", (int) count, "Document is indexed and ready.");
        }
        return new IngestStatusDto(attachmentId, "PENDING", 0, "No chunks found for this attachment.");
    }

    private AttachmentMeta requireAttachment(Long orgId, Long attachmentId) {
        if (attachmentService.getAttachments(List.of(attachmentId)).isEmpty()) {
            throw new ResourceNotFoundException("Attachment with ID " + attachmentId + " was not found in this organization");
        }
        return ingestionJob.loadAttachment(orgId, attachmentId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Attachment with ID " + attachmentId + " was not found in this organization"));
    }

    private void verifyProjectOwnership(AttachmentMeta attachment, Long projectId) {
        ProjectDto project = projectService.getAProject(projectId);
        boolean ownerMatches = projectId.equals(attachment.projectFkId())
                || (isProjectEntityType(attachment.entityType()) && projectId.equals(attachment.entityId()));
        boolean listedOnProject = project.getAttachments() != null
                && project.getAttachments().stream().anyMatch(a -> attachment.id().equals(a.getId()));
        if (!ownerMatches && !listedOnProject) {
            throw new IllegalArgumentException(
                    "Attachment " + attachment.id() + " does not belong to project " + projectId);
        }
        ProjectReach reach = callerAccess.projectsReached(DocumentsAccess.AREA, AccessPermission.READ);
        if (!reach.everything() && (!reach.admits(projectId) || !attachment.sharedWithClient())) {
            throw new AccessDeniedException(
                    "You do not have access to attachment " + attachment.id() + " on project " + projectId);
        }
    }

    private Long currentUserId() {
        Long userId = userContext.getCurrentUserId();
        if (userId == null) {
            throw new AccessDeniedException("You have no account in this organization, so there is nobody to record as ingesting.");
        }
        return userId;
    }

    private static boolean isProjectEntityType(String entityType) {
        if (entityType == null) {
            return false;
        }
        String normalized = entityType.trim().toUpperCase(Locale.ROOT);
        return normalized.equals("PROJECT") || normalized.equals("PROJECTS");
    }

    private byte[] downloadBytes(AttachmentMeta attachment) {
        String key = attachment.storageKey();
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Attachment " + attachment.id() + " has no server-set storage key.");
        }
        Optional<FileStorageService.StoredObject> stored = fileStorageService.readObject(key, MAX_DOCUMENT_BYTES);
        return stored.orElseThrow(() -> new IllegalStateException(
                "Failed to download attachment bytes for key: " + key)).content();
    }

    private void recordEmbeddingUsage(Long userId, Long attachmentId, Long projectId, String model,
                                      int embeddingTokens, long latencyMs, boolean succeeded) {
        long costMicros = (long) embeddingTokens * properties.getCost().getEmbeddingTokenMicros();
        Map<String, Object> scope = Map.of("projectId", projectId, "attachmentId", attachmentId);
        Map<String, Object> answer = Map.of("message", succeeded ? "Document ingested" : "Document ingestion failed");
        queryLogService.record(new QueryLogService.Entry(
                projectId,
                userId,
                "ingest attachment " + attachmentId,
                scope,
                List.of("ingest"),
                List.of(),
                succeeded ? AskOutcome.ANSWERED : AskOutcome.UNAVAILABLE,
                answer,
                model,
                "",
                0,
                0,
                embeddingTokens,
                costMicros,
                Math.max(0L, latencyMs)));
    }
}
