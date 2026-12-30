package org.tornotron.echno_backend.modules.assistant.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.domain.AssistantDocumentUnit;

/**
 * OpenAI-compatible client for chat completions and document/query embeddings using the JDK
 * {@link HttpClient} with whole-exchange timeouts and an optional forward proxy.
 *
 * <p>Using {@code sendAsync(...).get(exchangeTimeout)} bounds the entire exchange — connect,
 * request send, response headers, and complete response-body read — so a slow or dripping upstream
 * cannot hold a request thread past the deadline.
 *
 * <p>Chat calls are never retried because a caller is waiting live. Embeddings calls (used during
 * ingestion) allow one bounded retry with backoff only on HTTP 429, 5xx, I/O errors, or timeouts.
 */
@Slf4j
@Component
@AssistantModuleEnabled
@ConditionalOnProperty(prefix = "echno.assistant.llm", name = "client", havingValue = "http", matchIfMissing = true)
public class HttpLlmClient implements AssistantLlmClient, AutoCloseable {

    private static final int MAX_ERROR_BODY_LOG_CHARS = 500;
    private static final int EMBED_MAX_ATTEMPTS = 2;
    private static final long EMBED_RETRY_BACKOFF_MS = 200L;

    private final AssistantLlmProperties props;
    private final AssistantProperties assistantProps;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public HttpLlmClient(AssistantLlmProperties props, AssistantProperties assistantProps) {
        this.props = props;
        this.assistantProps = assistantProps;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(Math.max(1, props.getConnectTimeoutSeconds())));
        String proxyHost = props.getProxyHost();
        if (proxyHost != null && !proxyHost.isBlank()) {
            builder.proxy(ProxySelector.of(new InetSocketAddress(proxyHost, props.getProxyPort())));
        }
        this.httpClient = builder.build();
    }

    /** Fails loudly at startup if {@code echno.assistant.embeddings.dimension} does not match the vector column. */
    @PostConstruct
    void validateEmbeddingDimension() {
        int configured = assistantProps.getEmbeddings().getDimension();
        if (configured != AssistantDocumentUnit.EMBEDDING_DIMENSION) {
            throw new IllegalStateException(
                    "echno.assistant.embeddings.dimension (" + configured
                            + ") must match AssistantDocumentUnit.EMBEDDING_DIMENSION ("
                            + AssistantDocumentUnit.EMBEDDING_DIMENSION + ").");
        }
    }

    @PreDestroy
    @Override
    public void close() {
        httpClient.close();
    }

    @Override
    public boolean isConfigured() {
        return props.getApiKey() != null && !props.getApiKey().isBlank();
    }

    @Override
    public LlmResponse chat(String system, String user) {
        return chat(system, user, null);
    }

    @Override
    public LlmResponse chat(String system, String user, Duration timeout) {
        if (!isConfigured()) {
            throw new LlmUnavailableException("The assistant's language model is not configured.");
        }
        Duration exchangeTimeout = exchangeTimeout(timeout);
        HttpResponse<String> response = sendWithDeadline(
                endpointUri(props.getBaseUrl(), "/chat/completions"),
                props.getApiKey(),
                buildChatBody(system, user),
                exchangeTimeout,
                "language model");
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.error("Assistant model call failed with HTTP {}: {}", response.statusCode(), truncateForLog(response.body()));
            throw new LlmUnavailableException("The assistant's language model could not be reached. Try again in a moment.");
        }
        return readChat(response.body());
    }

    @Override
    public EmbeddingResponse embedWithUsage(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return new EmbeddingResponse(List.of(), 0);
        }
        String model = assistantProps.getEmbeddings().getModel();
        if (model == null || model.isBlank()) {
            throw new LlmUnavailableException("The assistant's embeddings model is not configured.");
        }
        String embeddingsBaseUrl = assistantProps.getEmbeddings().getBaseUrl();
        if (embeddingsBaseUrl == null || embeddingsBaseUrl.isBlank()) {
            embeddingsBaseUrl = props.getBaseUrl();
        }
        String apiKey = resolveEmbeddingsApiKey(embeddingsBaseUrl);
        if (apiKey == null || apiKey.isBlank()) {
            throw new LlmUnavailableException("The assistant's embeddings endpoint is not configured.");
        }

        URI uri = endpointUri(embeddingsBaseUrl, "/embeddings");
        String requestJson = buildEmbeddingsBody(model, texts);
        Duration exchangeTimeout = exchangeTimeout(null);

        for (int attempt = 1; attempt <= EMBED_MAX_ATTEMPTS; attempt++) {
            boolean canRetry = attempt < EMBED_MAX_ATTEMPTS;
            try {
                HttpResponse<String> response = sendWithDeadline(
                        uri, apiKey, requestJson, exchangeTimeout, "embeddings endpoint");
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return readEmbeddings(response.body(), texts.size());
                }
                if (canRetry && (status == 429 || status >= 500)) {
                    log.warn("Assistant embeddings call returned HTTP {} on attempt {}/{}; retrying",
                            status, attempt, EMBED_MAX_ATTEMPTS);
                    sleepBackoff();
                    continue;
                }
                log.error("Assistant embeddings call failed with HTTP {}: {}", status, truncateForLog(response.body()));
                throw new LlmUnavailableException("The assistant's embeddings endpoint could not be reached. Try again in a moment.");
            } catch (LlmUnavailableException e) {
                if (canRetry && isRetryableFailure(e.getCause())) {
                    log.warn("Assistant embeddings call failed on attempt {}/{}; retrying: {}",
                            attempt, EMBED_MAX_ATTEMPTS, e.getMessage());
                    sleepBackoff();
                    continue;
                }
                throw e;
            }
        }
        throw new LlmUnavailableException("The assistant's embeddings endpoint could not be reached. Try again in a moment.");
    }

    private String resolveEmbeddingsApiKey(String embeddingsBaseUrl) {
        String configured = assistantProps.getEmbeddings().getApiKey();
        if (configured != null && !configured.isBlank()) {
            return configured;
        }
        // Only reuse the chat API key when both URLs point to the same origin/base URL so a chat
        // credential is never sent to a different third-party embeddings host.
        if (sameBaseUrl(props.getBaseUrl(), embeddingsBaseUrl)) {
            return props.getApiKey();
        }
        return null;
    }

    private static boolean sameBaseUrl(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return normalizeBaseUrl(a).equals(normalizeBaseUrl(b));
    }

    private static String normalizeBaseUrl(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static boolean isRetryableFailure(Throwable cause) {
        // JsonProcessingException extends IOException in Jackson 2.x; a malformed 200 body must not be retried and paid for twice.
        if (cause instanceof JsonProcessingException) {
            return false;
        }
        return cause instanceof IOException
                || cause instanceof HttpTimeoutException
                || cause instanceof TimeoutException;
    }

    private static void sleepBackoff() {
        try {
            Thread.sleep(EMBED_RETRY_BACKOFF_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("The assistant's embeddings call was interrupted.", e);
        }
    }

    private HttpResponse<String> sendWithDeadline(URI uri,
                                                  String apiKey,
                                                  String requestJson,
                                                  Duration exchangeTimeout,
                                                  String targetName) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(exchangeTimeout)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestJson, StandardCharsets.UTF_8))
                .build();

        // Bound the complete exchange (headers AND response-body reads) on wall-clock time;
        // HttpRequest.timeout alone can wait past the budget while a slow upstream drips bytes.
        CompletableFuture<HttpResponse<String>> future =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        try {
            return future.get(exchangeTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("Assistant {} call timed out after {} ms", targetName, exchangeTimeout.toMillis(), e);
            throw new LlmUnavailableException("This question took too long to answer. Try again in a moment.", e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("The assistant's " + targetName + " call was interrupted.", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException) {
                log.warn("Assistant {} call timed out after {} ms", targetName, exchangeTimeout.toMillis(), cause);
                throw new LlmUnavailableException("This question took too long to answer. Try again in a moment.", cause);
            }
            // Upstream exceptions can carry response details that belong in the log, not the reply.
            log.error("Assistant {} call failed: {}", targetName, cause == null ? e.getMessage() : cause.getMessage(), cause);
            throw new LlmUnavailableException("The assistant's " + targetName + " could not be reached. Try again in a moment.",
                    cause == null ? e : cause);
        }
    }

    private static String truncateForLog(String body) {
        if (body == null) {
            return "";
        }
        return body.length() > MAX_ERROR_BODY_LOG_CHARS
                ? body.substring(0, MAX_ERROR_BODY_LOG_CHARS) + "... [truncated]"
                : body;
    }

    private Duration exchangeTimeout(Duration budget) {
        long readMs = TimeUnit.SECONDS.toMillis(Math.max(1, props.getReadTimeoutSeconds()));
        if (budget == null) {
            return Duration.ofMillis(readMs);
        }
        if (budget.isZero() || budget.isNegative()) {
            throw new LlmUnavailableException("This question took too long to answer. Try again in a moment.");
        }
        long budgetMs = Math.max(1L, budget.toMillis());
        return Duration.ofMillis(Math.min(readMs, budgetMs));
    }

    private static URI endpointUri(String baseUrl, String path) {
        return UriComponentsBuilder.fromUriString(baseUrl)
                .path(path)
                .build()
                .toUri();
    }

    private LlmResponse readChat(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            String content = root.path("choices").path(0).path("message").path("content").asText(null);
            if (content == null || content.isBlank()) {
                throw new LlmUnavailableException("The assistant's language model returned an empty answer.");
            }
            JsonNode usage = root.path("usage");
            return new LlmResponse(content, usage.path("prompt_tokens").asInt(0),
                    usage.path("completion_tokens").asInt(0), props.getModel(), props.getModelVersion());
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.error("Assistant model response could not be read: {}", e.getMessage(), e);
            throw new LlmUnavailableException("The assistant's language model returned an answer that could not be read.", e);
        }
    }

    private EmbeddingResponse readEmbeddings(String body, int expectedCount) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode usage = root.path("usage");
            int totalTokens = Math.max(0, usage.path("total_tokens").asInt(usage.path("prompt_tokens").asInt(0)));
            JsonNode dataNode = root.path("data");
            if (!dataNode.isArray()) {
                throw new LlmUnavailableException("The embeddings endpoint returned an unexpected response shape.", totalTokens);
            }
            if (dataNode.size() != expectedCount) {
                throw new LlmUnavailableException("The embeddings endpoint returned " + dataNode.size()
                        + " vectors for " + expectedCount + " inputs.", totalTokens);
            }
            float[][] ordered = new float[expectedCount][];
            for (int i = 0; i < dataNode.size(); i++) {
                JsonNode item = dataNode.get(i);
                JsonNode indexNode = item.path("index");
                int idx = indexNode.isIntegralNumber() ? indexNode.asInt() : -1;
                if (idx < 0 || idx >= expectedCount) {
                    throw new LlmUnavailableException("Embedding item is missing a valid index in range 0.."
                            + (expectedCount - 1) + ".", totalTokens);
                }
                if (ordered[idx] != null) {
                    throw new LlmUnavailableException("Embeddings endpoint returned duplicate index " + idx + ".", totalTokens);
                }
                JsonNode vecNode = item.path("embedding");
                if (!vecNode.isArray()) {
                    throw new LlmUnavailableException("Embedding item at index " + idx + " is missing an array vector.", totalTokens);
                }
                if (vecNode.size() != AssistantDocumentUnit.EMBEDDING_DIMENSION) {
                    throw new LlmUnavailableException("Embedding vector at index " + idx + " had dimension "
                            + vecNode.size() + ", expected " + AssistantDocumentUnit.EMBEDDING_DIMENSION + ".", totalTokens);
                }
                float[] vec = new float[vecNode.size()];
                for (int j = 0; j < vecNode.size(); j++) {
                    JsonNode entry = vecNode.get(j);
                    if (!entry.isNumber()) {
                        throw new LlmUnavailableException("Embedding vector at index " + idx
                                + " contains a non-numeric entry at position " + j + ".", totalTokens);
                    }
                    float value = (float) entry.asDouble();
                    if (!Float.isFinite(value)) {
                        throw new LlmUnavailableException("Embedding vector at index " + idx
                                + " contains a non-finite entry at position " + j + ".", totalTokens);
                    }
                    vec[j] = value;
                }
                ordered[idx] = vec;
            }
            for (int i = 0; i < ordered.length; i++) {
                if (ordered[i] == null) {
                    throw new LlmUnavailableException("Embeddings endpoint omitted vector for index " + i + ".", totalTokens);
                }
            }
            return new EmbeddingResponse(Arrays.asList(ordered), totalTokens);
        } catch (LlmUnavailableException e) {
            throw e;
        } catch (Exception e) {
            log.error("Assistant embeddings response could not be read: {}", e.getMessage(), e);
            throw new LlmUnavailableException("The embeddings endpoint returned an answer that could not be read.", e);
        }
    }

    private String buildChatBody(String system, String user) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            root.put("model", props.getModel());
            root.put("max_tokens", props.getMaxTokens());
            root.put("temperature", props.getTemperature());
            ArrayNode messages = root.putArray("messages");
            messages.addObject().put("role", "system").put("content", system);
            messages.addObject().put("role", "user").put("content", user);
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new LlmUnavailableException("The assistant's language model request could not be built.", e);
        }
    }

    private String buildEmbeddingsBody(String model, List<String> texts) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            root.put("model", model);
            ArrayNode inputArr = root.putArray("input");
            for (String t : texts) {
                inputArr.add(t);
            }
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new LlmUnavailableException("The assistant's embeddings request could not be built.", e);
        }
    }
}
