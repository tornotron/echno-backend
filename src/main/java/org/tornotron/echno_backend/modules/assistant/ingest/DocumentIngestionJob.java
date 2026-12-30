package org.tornotron.echno_backend.modules.assistant.ingest;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.tornotron.echno_backend.common.entity.Attachment;
import org.tornotron.echno_backend.common.exception.TenantIdMissingException;
import org.tornotron.echno_backend.common.multitenancy.TenantScopedJobRunner;
import org.tornotron.echno_backend.common.repository.AttachmentRepository;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.domain.AssistantDocumentUnit;
import org.tornotron.echno_backend.modules.assistant.dto.IngestStatusDto;
import org.tornotron.echno_backend.modules.assistant.repository.AssistantDocumentUnitRepository;
import org.tornotron.echno_backend.organization.Organization;

/**
 * Executes short tenant-scoped database transactions for document ingestion.
 *
 * <p>Download, extraction, chunking, and embedding calls happen outside any transaction in
 * {@link DocumentIngestionService}; this job opens short transactions via
 * {@link TenantScopedJobRunner#callForTenantInTransaction(Long, java.util.concurrent.Callable)}
 * only to read server-set attachment metadata, read existing hashes, and persist the final
 * {@link AssistantDocumentUnit} rows under Hibernate's {@code orgFilter}.
 */
@Slf4j
@Component
@AssistantModuleEnabled
public class DocumentIngestionJob {

    /** Server-authoritative attachment metadata copied out of the read transaction. */
    public record AttachmentMeta(Long id,
                                 String storageKey,
                                 String contentType,
                                 String fileName,
                                 String entityType,
                                 Long entityId,
                                 Long projectFkId,
                                 boolean sharedWithClient) {
    }

    private final TenantScopedJobRunner tenantRunner;
    private final TransactionRetryTemplate retryTemplate;
    private final AttachmentRepository attachmentRepository;
    private final AssistantDocumentUnitRepository unitRepository;
    private final EntityManager entityManager;

    public DocumentIngestionJob(TenantScopedJobRunner tenantRunner,
                                TransactionRetryTemplate retryTemplate,
                                AttachmentRepository attachmentRepository,
                                AssistantDocumentUnitRepository unitRepository,
                                EntityManager entityManager) {
        this.tenantRunner = tenantRunner;
        this.retryTemplate = retryTemplate;
        this.attachmentRepository = attachmentRepository;
        this.unitRepository = unitRepository;
        this.entityManager = entityManager;
    }

    /**
     * Loads the attachment's server-set storage key and owner fields inside the caller's tenant.
     */
    public Optional<AttachmentMeta> loadAttachment(Long orgId, Long attachmentId) {
        requireOrg(orgId);
        return tenantRunner.callForTenantInTransaction(orgId, () ->
                attachmentRepository.findByIdAndOrganization_Id(attachmentId, orgId)
                        .map(DocumentIngestionJob::toMeta));
    }

    /**
     * Loads previously persisted embeddings created by {@code embeddingModel}, keyed by content
     * hash so unchanged chunks from the same model can be reused without another embeddings call.
     */
    public Map<String, float[]> loadExistingEmbeddings(Long orgId, Long attachmentId, String embeddingModel) {
        requireOrg(orgId);
        return tenantRunner.callForTenantInTransaction(orgId, () -> {
            List<AssistantDocumentUnit> existingUnits = unitRepository.findByAttachmentId(attachmentId);
            Map<String, float[]> byHash = new HashMap<>();
            for (AssistantDocumentUnit unit : existingUnits) {
                if (unit.getContentHash() != null
                        && unit.getEmbedding() != null
                        && Objects.equals(embeddingModel, unit.getEmbeddingModel())) {
                    byHash.put(unit.getContentHash(), unit.getEmbedding());
                }
            }
            return byHash;
        });
    }

    /**
     * Replaces an attachment's document units in a single short tenant-scoped transaction.
     */
    public IngestStatusDto replaceUnits(Long orgId,
                                        Long attachmentId,
                                        Long projectId,
                                        List<DocChunk> chunks,
                                        Map<String, float[]> embeddingsByHash,
                                        String embeddingModel,
                                        int reusedCount) {
        requireOrg(orgId);
        return tenantRunner.callForTenant(orgId, () ->
                retryTemplate.execute("DocumentIngestionJob.replaceUnits", () -> {
                    if (unitRepository.countByAttachmentId(attachmentId) > 0) {
                        unitRepository.deleteByAttachmentId(attachmentId);
                        unitRepository.flush();
                    }

                    Organization org = entityManager.getReference(Organization.class, orgId);
                    List<AssistantDocumentUnit> toSave = new ArrayList<>(chunks.size());
                    for (DocChunk chunk : chunks) {
                        float[] vector = embeddingsByHash.get(chunk.contentHash());
                        if (vector == null || vector.length != AssistantDocumentUnit.EMBEDDING_DIMENSION) {
                            throw new IllegalStateException("Missing or invalid embedding for chunk " + chunk.chunkIndex());
                        }

                        AssistantDocumentUnit unit = new AssistantDocumentUnit();
                        unit.setOrganization(org);
                        unit.setProjectId(projectId);
                        unit.setAttachmentId(attachmentId);
                        unit.setChunkIndex(chunk.chunkIndex());
                        unit.setPageNo(chunk.pageNo());
                        unit.setCharStart(chunk.charStart());
                        unit.setCharEnd(chunk.charEnd());
                        unit.setContent(chunk.content());
                        unit.setContentHash(chunk.contentHash());
                        unit.setEmbedding(vector);
                        unit.setEmbeddingModel(embeddingModel);
                        toSave.add(unit);
                    }

                    unitRepository.saveAll(toSave);
                    log.info("Successfully ingested attachment {} into {} assistant document chunks (reused {}, newly embedded {})",
                            attachmentId, toSave.size(), reusedCount, toSave.size() - reusedCount);
                    return new IngestStatusDto(attachmentId, "COMPLETED", toSave.size(), "Document ingested successfully.");
                }));
    }

    private static AttachmentMeta toMeta(Attachment attachment) {
        Long projectFkId = attachment.getProject() == null ? null : attachment.getProject().getId();
        return new AttachmentMeta(
                attachment.getId(),
                attachment.getStorageKey(),
                attachment.getContentType(),
                attachment.getOriginalFilename(),
                attachment.getEntityType(),
                attachment.getEntityId(),
                projectFkId,
                attachment.isSharedWithClient());
    }

    private static void requireOrg(Long orgId) {
        if (orgId == null) {
            throw new TenantIdMissingException("Cannot run document ingestion job without an organization id");
        }
    }
}
