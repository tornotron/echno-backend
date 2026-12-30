package org.tornotron.echno_backend.modules.assistant.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.tornotron.echno_backend.modules.assistant.AssistantProperties;
import org.tornotron.echno_backend.modules.assistant.domain.AssistantDocumentUnit;

class HttpLlmClientTest {

    @Test
    void zeroOrNegativeRemainingBudgetFailsFastAsUnavailable() {
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        try (HttpLlmClient client = new HttpLlmClient(props, new AssistantProperties())) {
            assertThatThrownBy(() -> client.chat("sys", "usr", Duration.ZERO))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("too long");
        }
    }

    @Test
    void abortsDrippingUpstreamInsideWholeExchangeBudget() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("{\"choices\":[{\"message\":{\"content\":\"".getBytes(StandardCharsets.UTF_8));
                out.flush();
                for (int i = 0; i < 25; i++) {
                    Thread.sleep(100);
                    out.write('a');
                    out.flush();
                }
            } catch (Exception ignored) {
                // Client is expected to abort once the deadline expires.
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, null)) {
            long startNanos = System.nanoTime();
            assertThatThrownBy(() -> client.chat("sys", "usr", Duration.ofMillis(400)))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("too long");
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertThat(elapsedMs).isLessThan(1500L);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void succeedsWhenResponseCompletesWithinBudget() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] payload = """
                    {"choices":[{"message":{"content":"{\\"ok\\":true}"}}],"usage":{"prompt_tokens":12,"completion_tokens":5}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, null)) {
            LlmResponse response = client.chat("sys", "usr", Duration.ofSeconds(5));
            assertThat(response.content()).isEqualTo("{\"ok\":true}");
            assertThat(response.promptTokens()).isEqualTo(12);
            assertThat(response.completionTokens()).isEqualTo(5);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void non2xxResponseThrowsWithoutLeakingUpstreamBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] payload = "upstream secret detail 999".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(502, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, null)) {
            assertThatThrownBy(() -> client.chat("sys", "usr", Duration.ofSeconds(5)))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageNotContaining("secret")
                    .hasMessageNotContaining("999");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void preservesQueryParametersWhenAppendingChatCompletionsPath() throws Exception {
        AtomicReference<String> seenUri = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            seenUri.set(exchange.getRequestURI().toString());
            byte[] payload = """
                    {"choices":[{"message":{"content":"{\\"ok\\":true}"}}],"usage":{"prompt_tokens":1,"completion_tokens":1}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1?api-version=2026-01");
        try (HttpLlmClient client = new HttpLlmClient(props, new AssistantProperties())) {
            LlmResponse response = client.chat("sys", "usr", Duration.ofSeconds(5));
            assertThat(response.content()).isEqualTo("{\"ok\":true}");
            assertThat(seenUri.get()).isEqualTo("/v1/chat/completions?api-version=2026-01");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedFailsFastWhenModelIsEmpty() {
        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.getEmbeddings().setApiKey("sk-embed");
        assistantProps.getEmbeddings().setModel("");
        try (HttpLlmClient client = new HttpLlmClient(new AssistantLlmProperties(), assistantProps)) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("hello")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("model is not configured");
        }
    }

    @Test
    void embedDoesNotSendChatApiKeyToDifferentHost() {
        AssistantLlmProperties llmProps = new AssistantLlmProperties();
        llmProps.setApiKey("sk-chat-secret");
        llmProps.setBaseUrl("https://chat-host.example/v1");
        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.getEmbeddings().setBaseUrl("https://other-embed-host.example/v1");
        assistantProps.getEmbeddings().setApiKey("");
        assistantProps.getEmbeddings().setModel("bge-m3");
        try (HttpLlmClient client = new HttpLlmClient(llmProps, assistantProps)) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("hello")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("not configured");
        }
    }

    @Test
    void validatesEmbeddingDimensionAgainstVectorColumnAtStartup() {
        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.getEmbeddings().setDimension(1536);
        try (HttpLlmClient client = new HttpLlmClient(new AssistantLlmProperties(), assistantProps)) {
            assertThatThrownBy(client::validateEmbeddingDimension)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("1536")
                    .hasMessageContaining("1024");
        }
    }

    @Test
    void embedOrdersVectorsByIndexAndReturnsReportedUsage() throws Exception {
        String v0 = vectorJson(1.0f, AssistantDocumentUnit.EMBEDDING_DIMENSION);
        String v1 = vectorJson(2.0f, AssistantDocumentUnit.EMBEDDING_DIMENSION);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            byte[] payload = ("{\"data\":[{\"index\":1,\"embedding\":" + v1 + "},{\"index\":0,\"embedding\":" + v0
                    + "}],\"usage\":{\"total_tokens\":42}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            EmbeddingResponse res = client.embedWithUsage(List.of("first", "second"));
            assertThat(res.totalTokens()).isEqualTo(42);
            assertThat(res.vectors()).hasSize(2);
            assertThat(res.vectors().get(0)[0]).isEqualTo(1.0f);
            assertThat(res.vectors().get(1)[0]).isEqualTo(2.0f);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedRejectsShortResponse() throws Exception {
        String v0 = vectorJson(1.0f, AssistantDocumentUnit.EMBEDDING_DIMENSION);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            byte[] payload = ("{\"data\":[{\"index\":0,\"embedding\":" + v0 + "}]}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("first", "second")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("returned 1 vectors for 2 inputs");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedRejectsWrongDimensionVector() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            byte[] payload = "{\"data\":[{\"index\":0,\"embedding\":[1.0,2.0,3.0]}]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("first")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("expected 1024");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedRetriesOnceOn5xxAndSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        String v0 = vectorJson(3.0f, AssistantDocumentUnit.EMBEDDING_DIMENSION);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            if (calls.incrementAndGet() == 1) {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
                return;
            }
            byte[] payload = ("{\"data\":[{\"index\":0,\"embedding\":" + v0 + "}],\"usage\":{\"prompt_tokens\":9}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            EmbeddingResponse res = client.embedWithUsage(List.of("retry me"));
            assertThat(calls.get()).isEqualTo(2);
            assertThat(res.totalTokens()).isEqualTo(9);
            assertThat(res.vectors().get(0)[0]).isEqualTo(3.0f);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedAbortsDrippingResponseInsideWholeExchangeBudget() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/v1/embeddings", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write("{\"data\":[".getBytes(StandardCharsets.UTF_8));
                out.flush();
                for (int i = 0; i < 30; i++) {
                    Thread.sleep(150);
                    out.write(' ');
                    out.flush();
                }
            } catch (Exception ignored) {
                // Expected abort.
            }
        });
        server.start();
        AssistantLlmProperties llmProps = new AssistantLlmProperties();
        llmProps.setApiKey("sk-test");
        llmProps.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        llmProps.setConnectTimeoutSeconds(2);
        llmProps.setReadTimeoutSeconds(1);
        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.getEmbeddings().setBaseUrl(llmProps.getBaseUrl());
        assistantProps.getEmbeddings().setApiKey("sk-embed");
        assistantProps.getEmbeddings().setModel("bge-m3");
        try (HttpLlmClient client = new HttpLlmClient(llmProps, assistantProps)) {
            long startNanos = System.nanoTime();
            assertThatThrownBy(() -> client.embedWithUsage(List.of("slow")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("too long");
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertThat(elapsedMs).isLessThan(4000L);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedAttachesReportedUsageTokensWhenValidationFails() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            byte[] payload = "{\"data\":[{\"index\":0,\"embedding\":[1.0,2.0]}],\"usage\":{\"total_tokens\":55}}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("first")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("expected 1024")
                    .satisfies(ex -> assertThat(((LlmUnavailableException) ex).getReportedTokens()).isEqualTo(55));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedRejectsNonNumericAndNonFiniteVectorEntries() throws Exception {
        String nullVector = vectorJsonWithEntryAt(1, "null", AssistantDocumentUnit.EMBEDDING_DIMENSION);
        String infVector = vectorJsonWithEntryAt(2, "1e40", AssistantDocumentUnit.EMBEDDING_DIMENSION);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger calls = new AtomicInteger();
        server.createContext("/v1/embeddings", exchange -> {
            String vec = calls.getAndIncrement() == 0 ? nullVector : infVector;
            byte[] payload = ("{\"data\":[{\"index\":0,\"embedding\":" + vec + "}],\"usage\":{\"total_tokens\":17}}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("null-entry")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("index 0")
                    .hasMessageContaining("non-numeric")
                    .hasMessageContaining("position 1")
                    .satisfies(ex -> assertThat(((LlmUnavailableException) ex).getReportedTokens()).isEqualTo(17));

            assertThatThrownBy(() -> client.embedWithUsage(List.of("inf-entry")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("index 0")
                    .hasMessageContaining("non-finite")
                    .hasMessageContaining("position 2")
                    .satisfies(ex -> assertThat(((LlmUnavailableException) ex).getReportedTokens()).isEqualTo(17));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void embedDoesNotRetryMalformed200JsonResponse() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            calls.incrementAndGet();
            byte[] payload = "{not-valid-json".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server, "bge-m3")) {
            assertThatThrownBy(() -> client.embedWithUsage(List.of("once")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessageContaining("could not be read");
            assertThat(calls.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    private static HttpLlmClient clientFor(HttpServer server, String embeddingModel) {
        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        props.setBaseUrl(baseUrl);
        props.setConnectTimeoutSeconds(5);
        props.setReadTimeoutSeconds(10);
        AssistantProperties assistantProps = new AssistantProperties();
        assistantProps.getEmbeddings().setBaseUrl(baseUrl);
        assistantProps.getEmbeddings().setApiKey("sk-embed");
        if (embeddingModel != null) {
            assistantProps.getEmbeddings().setModel(embeddingModel);
        }
        return new HttpLlmClient(props, assistantProps);
    }

    private static String vectorJson(float first, int dim) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < dim; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(i == 0 ? first : 0.0f);
        }
        return sb.append(']').toString();
    }

    private static String vectorJsonWithEntryAt(int pos, String rawJsonValue, int dim) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < dim; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(i == pos ? rawJsonValue : "0.0");
        }
        return sb.append(']').toString();
    }
}
