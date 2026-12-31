package org.tornotron.echno_backend.modules.bim;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.tornotron.echno_backend.common.retry.TransactionRetryTemplate;
import org.tornotron.echno_backend.common.retry.TransactionalWorkRunner;
import org.tornotron.echno_backend.modules.bim.importer.BimImportIngestor;
import org.tornotron.echno_backend.modules.bim.importer.BimImportPipeline;

/** A database conflict restarts the ingestion; anything else fails the version at once. */
class BimImportPipelineTest {

    private final BimImportIngestor ingestor = mock(BimImportIngestor.class);
    private final BimImportPipeline pipeline = new BimImportPipeline(ingestor,
            new TransactionRetryTemplate(new TransactionalWorkRunner(), new SimpleMeterRegistry(), 4, 0, 0));
    private final UUID jobId = UUID.randomUUID();

    @Test
    void aSerializationConflictIsRetriedAndNotRecordedAsAFailure() throws IOException {
        when(ingestor.ingest(jobId, "node"))
                .thenThrow(new CannotAcquireLockException("restart transaction", new SQLException("retry", "40001")))
                .thenReturn(null);

        pipeline.ingest(jobId, "node");

        verify(ingestor, times(2)).ingest(jobId, "node");
        verify(ingestor, never()).markFailed(any(), any(), any());
    }

    @Test
    void anUnreadableFileFailsTheVersionWithoutARetry() throws IOException {
        when(ingestor.ingest(jobId, "node")).thenThrow(new IOException("meta.json could not be read"));

        pipeline.ingest(jobId, "node");

        verify(ingestor, times(1)).ingest(jobId, "node");
        verify(ingestor).markFailed(jobId, "Import could not be read into Echno: meta.json could not be read", "node");
    }
}
