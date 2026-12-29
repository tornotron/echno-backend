package org.tornotron.echno_backend.modules.assistant.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import org.tornotron.echno_backend.modules.assistant.AssistantModuleEnabled;

/**
 * The chat call to an OpenAI-compatible endpoint, using the JDK {@link HttpClient} with a
 * whole-exchange timeout and an optional forward proxy.
 *
 * <p>Using {@link HttpRequest.Builder#timeout(Duration)} bounds the entire exchange — connect,
 * request send, response headers, and complete response-body read — so a slow or dripping upstream
 * cannot hold a request thread past the ask deadline. Nothing here is retried. A failed call is
 * reported as {@link LlmUnavailableException} and the caller says so, because a retry inside a
 * request that a person is waiting on only makes the wait longer.
 */
@Slf4j
@Component
@AssistantModuleEnabled
@ConditionalOnProperty(prefix = "echno.assistant.llm", name = "client", havingValue = "http", matchIfMissing = true)
public class HttpLlmClient implements AssistantLlmClient, AutoCloseable {

    private static final int MAX_ERROR_BODY_LOG_CHARS = 500;

    private final AssistantLlmProperties props;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public HttpLlmClient(AssistantLlmProperties props) {
        this.props = props;
        HttpClient.Builder builder = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(Math.max(1, props.getConnectTimeoutSeconds())));
        String proxyHost = props.getProxyHost();
        if (proxyHost != null && !proxyHost.isBlank()) {
            builder.proxy(ProxySelector.of(new InetSocketAddress(proxyHost, props.getProxyPort())));
        }
        this.httpClient = builder.build();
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
        HttpRequest request;
        try {
            request = HttpRequest.newBuilder()
                    .uri(chatCompletionsUri())
                    .timeout(exchangeTimeout)
                    .header("Authorization", "Bearer " + props.getApiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody(system, user), StandardCharsets.UTF_8))
                    .build();
        } catch (Exception e) {
            log.error("Assistant model request could not be built: {}", e.getMessage(), e);
            throw new LlmUnavailableException("The assistant's language model could not be reached. Try again in a moment.", e);
        }

        // Bound the complete exchange (headers AND response-body reads) on wall-clock time;
        // HttpRequest.timeout alone can wait past the budget while a slow upstream drips bytes.
        CompletableFuture<HttpResponse<String>> future =
                httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        HttpResponse<String> response;
        try {
            response = future.get(exchangeTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            log.warn("Assistant model call timed out after {} ms", exchangeTimeout.toMillis(), e);
            throw new LlmUnavailableException("This question took too long to answer. Try again in a moment.", e);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new LlmUnavailableException("The assistant's language model call was interrupted.", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException) {
                log.warn("Assistant model call timed out after {} ms", exchangeTimeout.toMillis(), cause);
                throw new LlmUnavailableException("This question took too long to answer. Try again in a moment.", cause);
            }
            // Upstream exceptions can carry response details that belong in the log, not the reply.
            log.error("Assistant model call failed: {}", cause == null ? e.getMessage() : cause.getMessage(), cause);
            throw new LlmUnavailableException("The assistant's language model could not be reached. Try again in a moment.",
                    cause == null ? e : cause);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String body = response.body();
            String preview = body == null ? "" : (body.length() > MAX_ERROR_BODY_LOG_CHARS
                    ? body.substring(0, MAX_ERROR_BODY_LOG_CHARS) + "... [truncated]"
                    : body);
            log.error("Assistant model call failed with HTTP {}: {}", response.statusCode(), preview);
            throw new LlmUnavailableException("The assistant's language model could not be reached. Try again in a moment.");
        }
        return read(response.body());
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

    private URI chatCompletionsUri() {
        return UriComponentsBuilder.fromUriString(props.getBaseUrl())
                .path("/chat/completions")
                .build()
                .toUri();
    }

    private LlmResponse read(String body) {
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

    private String requestBody(String system, String user) throws Exception {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", props.getModel());
        root.put("max_tokens", props.getMaxTokens());
        root.put("temperature", props.getTemperature());
        ArrayNode messages = root.putArray("messages");
        messages.addObject().put("role", "system").put("content", system);
        messages.addObject().put("role", "user").put("content", user);
        return objectMapper.writeValueAsString(root);
    }
}
