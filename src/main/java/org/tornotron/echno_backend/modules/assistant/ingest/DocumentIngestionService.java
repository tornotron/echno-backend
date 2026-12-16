package org.tornotron.echno_backend.modules.assistant.ingest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.tornotron.echno_backend.common.entity.AttachmentDto;
import org.tornotron.echno_backend.common.exception.ResourceNotFoundException;
import org.tornotron.echno_backend.common.multitenancy.TenantContext;
import org.tornotron.echno_backend.common.service.AttachmentService;
import org.tornotron.echno_backend.common.service.FileStorageService;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.domain.AssistantDocumentUnit;
import org.tornotron.echno_backend.modules.assistant.dto.IngestStatusDto;
import org.tornotron.echno_backend.modules.assistant.llm.AssistantLlmClient;
import org.tornotron.echno_backend.modules.assistant.llm.LlmUnavailableException;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.project.ProjectService;
import org.tornotron.echno_backend.project.dto.ProjectDto;

/**
 * Orchestrates the extraction, chunking, embedding, and vector persistence of project documents.
 *
 * <p>Validates attachment and project ownership under the caller's tenant, downloads and extracts
 * text via {@link DocumentExtractor}, segments into paragraph-aware chunks via {@link Chunker},
 * deduplicates chunks via SHA-256 content hashes to reuse unchanged embeddings, embeds new chunks
 * outside any database transaction, and persists {@link AssistantDocumentUnit} rows in one short
 * transaction through {@link DocumentIngestionJob}.
 */
@Slf4j
@Service
@AssistantModuleEnabled
public class DocumentIngestionService {

    private static final long MAX_DOCUMENT_BYTES = 50_000_000L; // 50 MB

    private final AttachmentService attachmentService;
    private final ProjectService projectService;
    private final FileStorageService fileStorageService;
    private final DocumentExtractor documentExtractor;
    private final Chunker chunker;
    private final AssistantLlmClient llmClient;
    private final AssistantDocumentUnitRepository unitRepository;
    private final DocumentIngestionJob ingestionJob;
    private final AssistantProperties properties;

    @Value("${digital-ocean.cdn-endpoint:}")
    private String cdnEndpoint;

    public DocumentIngestionService(AttachmentService attachmentService,
                                  ProjectService projectService,
                                  FileStorageService fileStorageService,
                                  DocumentExtractor documentExtractor,
                                  @Autowired(required = false) Chunker chunker,
                                  AssistantLlmClient llmClient,
                                  AssistantDocumentUnitRepository unitRepository,
                                  DocumentIngestionJob ingestionJob,
                                  AssistantProperties properties) {
        this.attachmentService = attachmentService;
        this.projectService = projectService;
        this.fileStorageService = fileStorageService;
        this.documentExtractor = documentExtractor;
        this.properties = properties;
        this.chunker = chunker != null ? chunker : new Chunker(properties);
        this.llmClient = llmClient;
        this.unitRepository = unitRepository;
        this.ingestionJob = ingestionJob;
    }

    /**
     * Ingests an attachment into the assistant vector index.
     *
     * <p>Runs download, extraction, chunking, and embeddings calls outside any database transaction,
     * then delegates persistence to {@link DocumentIngestionJob} in a single short transaction.
     *
     * @param attachmentId the id of the attachment in the caller's organization
     * @param projectId    the project id the document belongs to, or null if organization-wide
     * @return status DTO with chunk count
     */
    public IngestStatusDto ingest(Long attachmentId, Long projectId) {
        Long orgId = TenantContext.getCurrentOrgId();
        if (orgId == null) {
            throw new IllegalStateException("Cannot ingest document without an active tenant context");
        }

        List<AttachmentDto> attachments = attachmentService.getAttachments(List.of(attachmentId));
        if (attachments.isEmpty()) {
            throw new ResourceNotFoundException("Attachment with ID " + attachmentId + " was not found in this organization");
        }
        AttachmentDto attachment = attachments.get(0);
        verifyProjectOwnership(attachmentId, projectId);

        byte[] bytes = downloadBytes(attachment);
        ExtractedDocument extracted = documentExtractor.extract(bytes, attachment.getContentType(), attachment.getFileName());
        List<DocChunk> chunks = chunker.chunk(extracted);

        if (chunks.isEmpty()) {
            log.info("Document {} yielded 0 text chunks during extraction", attachmentId);
            return new IngestStatusDto(attachmentId, "COMPLETED", 0, "Document contained no extractable text.");
        }

        Map<String, float[]> existingEmbeddingsByHash = ingestionJob.loadExistingEmbeddings(orgId, attachmentId);

        List<DocChunk> chunksNeedingEmbed = new ArrayList<>();
        for (DocChunk chunk : chunks) {
            if (!existingEmbeddingsByHash.containsKey(chunk.contentHash())) {
                chunksNeedingEmbed.add(chunk);
            }
        }

        Map<String, float[]> embeddingsByHash = new HashMap<>(existingEmbeddingsByHash);
        int batchSize = Math.max(1, properties.getEmbeddings().getBatchSize());

        for (int i = 0; i < chunksNeedingEmbed.size(); i += batchSize) {
            int end = Math.min(i + batchSize, chunksNeedingEmbed.size());
            List<DocChunk> batch = chunksNeedingEmbed.subList(i, end);
            List<String> texts = batch.stream().map(DocChunk::content).toList();
            List<float[]> vectors = llmClient.embed(texts);
            if (vectors == null || vectors.size() != batch.size()) {
                throw new LlmUnavailableException("Embeddings call returned "
                        + (vectors == null ? 0 : vectors.size()) + " vectors for " + batch.size() + " chunks.");
            }
            for (int j = 0; j < batch.size(); j++) {
                float[] vec = vectors.get(j);
                if (vec == null || vec.length != AssistantDocumentUnit.EMBEDDING_DIMENSION) {
                    throw new LlmUnavailableException("Embedding vector at index " + j + " had dimension "
                            + (vec == null ? 0 : vec.length) + ", expected "
                            + AssistantDocumentUnit.EMBEDDING_DIMENSION + ".");
                }
                embeddingsByHash.put(batch.get(j).contentHash(), vec);
            }
        }

        String embeddingModel = properties.getEmbeddings().getModel();
        if (embeddingModel == null || embeddingModel.isBlank()) {
            embeddingModel = "default";
        }
        int reusedCount = chunks.size() - chunksNeedingEmbed.size();
        return ingestionJob.replaceUnits(orgId, attachmentId, projectId, chunks, embeddingsByHash, embeddingModel, reusedCount);
    }

    /**
     * Returns ingestion status and chunk count for an attachment.
     */
    @Transactional(readOnly = true)
    public IngestStatusDto status(Long attachmentId) {
        long count = unitRepository.countByAttachmentId(attachmentId);
        if (count > 0) {
            return new IngestStatusDto(attachmentId, "COMPLETED", (int) count, "Document is indexed and ready.");
        }
        return new IngestStatusDto(attachmentId, "PENDING", 0, "No chunks found for this attachment.");
    }

    private void verifyProjectOwnership(Long attachmentId, Long projectId) {
        if (projectId == null) {
            return;
        }
        ProjectDto project = projectService.getAProject(projectId);
        boolean inProjectDto = project.getAttachments() != null
                && project.getAttachments().stream().anyMatch(a -> attachmentId.equals(a.getId()));
        if (inProjectDto) {
            return;
        }
        boolean inProjectAttachments = attachmentService.getAttachments("PROJECT", projectId).stream()
                .anyMatch(a -> attachmentId.equals(a.getId()));
        if (!inProjectAttachments) {
            throw new IllegalArgumentException(
                    "Attachment " + attachmentId + " does not belong to project " + projectId);
        }
    }

    private byte[] downloadBytes(AttachmentDto attachment) {
        String url = attachment.getUrl();
        Optional<String> maybeKey = fileStorageService.keyForStoredReference(url);
        String key = maybeKey.orElseGet(() -> extractKey(url));

        Optional<FileStorageService.StoredObject> stored = fileStorageService.readObject(key, MAX_DOCUMENT_BYTES);
        if (stored.isPresent()) {
            return stored.get().content();
        }

        // Fallback: try fileName directly if stored under a standard folder
        Optional<FileStorageService.StoredObject> byName = fileStorageService.readObject(attachment.getFileName(), MAX_DOCUMENT_BYTES);
        if (byName.isPresent()) {
            return byName.get().content();
        }

        throw new IllegalStateException("Failed to download attachment bytes for key: " + key);
    }

    private String extractKey(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        String clean = url.trim();
        if (clean.contains("?")) {
            clean = clean.substring(0, clean.indexOf('?'));
        }
        if (cdnEndpoint != null && !cdnEndpoint.isBlank()) {
            String prefix = cdnEndpoint.endsWith("/") ? cdnEndpoint : cdnEndpoint + "/";
            if (clean.startsWith(prefix)) {
                return clean.substring(prefix.length());
            }
        }
        int idx = clean.indexOf("://");
        if (idx != -1) {
            String path = clean.substring(idx + 3);
            int slash = path.indexOf('/');
            if (slash != -1) {
                String subPath = path.substring(slash + 1);
                int secondSlash = subPath.indexOf('/');
                if (secondSlash != -1) {
                    return subPath.substring(secondSlash + 1);
                }
                return subPath;
            }
        }
        return clean.startsWith("/") ? clean.substring(1) : clean;
    }
}
