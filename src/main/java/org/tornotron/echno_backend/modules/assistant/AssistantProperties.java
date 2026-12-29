package org.tornotron.echno_backend.modules.assistant;

import java.time.Duration;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The {@code echno.assistant.*} settings other than the model's own: how much evidence one
 * question may gather, how long a provider may take, how long a follow-up may lean on the last
 * question, and what a token costs. Every default is the spec's.
 */
@Data
@Component
@AssistantModuleEnabled
@ConfigurationProperties(prefix = "echno.assistant")
public class AssistantProperties {

    private Retrieval retrieval = new Retrieval();

    /** A follow-up may name the previous question only if it is younger than this. */
    private int followupWindowMinutes = 15;

    /** Overall wall-clock deadline for an entire ask request across model calls and retrieval. */
    private int askDeadlineSeconds = 30;

    private Cost cost = new Cost();

    private Embeddings embeddings = new Embeddings();

    private Ingest ingest = new Ingest();

    private Limits limits = new Limits();

    @Data
    public static class Retrieval {

        /** Most evidence units kept from any one provider. */
        private int unitsPerProvider = 20;

        /** Rough token budget for all evidence together, estimated at four characters a token. */
        private int evidenceTokenBudget = 4000;

        /** How long one provider may take before it counts as unavailable. */
        private int providerTimeoutSeconds = 8;

        /** Providers that may run at once. */
        private int maxParallel = 4;

        /** Bounded queue capacity for waiting retrieval tasks before rejecting as unavailable. */
        private int maxQueueSize = 16;

        /** Maximum chunks to retrieve from vector search. */
        private int documentK = 8;

        /** Maximum cosine/L2 distance threshold for document chunks to be accepted. */
        private double documentMaxDistance = 0.35;
    }

    /** Price per token in millionths of the billing currency; zero records tokens only. */
    @Data
    public static class Cost {

        private long promptTokenMicros = 0;

        private long completionTokenMicros = 0;

        private long embeddingTokenMicros = 0;
    }

    /** OpenAI-compatible embeddings endpoint and batch sizing used during document ingestion and query embedding. */
    @Data
    public static class Embeddings {

        private String baseUrl = "https://inference.do-ai.run/v1";

        /** Kept out of {@code toString()} so credentials never reach a log. */
        @ToString.Exclude
        private String apiKey = "";

        private String model = "";

        private int dimension = 1024;

        private int batchSize = 32;
    }

    /** Chunk sizing and overlap applied when indexing document attachments. */
    @Data
    public static class Ingest {

        private int targetChunkSize = 800;

        private int chunkOverlap = 100;
    }

    /**
     * Spending and request-rate guardrails checked before model calls run. A zero limit disables
     * that guardrail explicitly. Bucket settings are read only when a bucket is created (both
     * in-process and Redis), so tightening {@link #asksPerUser} does not affect an existing bucket
     * until it expires.
     */
    @Data
    public static class Limits {

        /** Maximum {@code ask} calls one user may start per {@link #userWindow}; zero disables it. */
        private int asksPerUser = 20;

        /**
         * Refill window for the per-user {@code ask} bucket. On in-process Caffeine buckets,
         * {@code AssistantAskLimiter} refuses values longer than the 6h idle retention at startup.
         * On Redis, {@code basedOnTimeForRefillingBucketUpToMax} keeps each bucket for its remaining
         * full refill time plus the configured margin ({@code echno.attempts.window} + 5m).
         */
        private Duration userWindow = Duration.ofHours(1);

        /**
         * Best-effort daily ceiling on language-model tokens an organization may consume per site
         * day before further model calls are declined; zero disables it. Because the check reads
         * logged usage plus the current run only, concurrent asks can overshoot this ceiling by
         * whatever tokens are in flight.
         */
        private long orgDailyTokenCap = 200_000L;
    }
}
