package org.tornotron.echno_backend.modules.assistant.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class HttpLlmClientTest {

    @Test
    void zeroOrNegativeRemainingBudgetFailsFastAsUnavailable() {
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        try (HttpLlmClient client = new HttpLlmClient(props)) {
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
                byte[] prefix = "{\"choices\":[{\"message\":{\"content\":\"".getBytes(StandardCharsets.UTF_8);
                out.write(prefix);
                out.flush();
                // Drip 1 byte every 100 ms (~2.5 s total) — shorter than any per-read timeout.
                for (int i = 0; i < 25; i++) {
                    Thread.sleep(100);
                    out.write('a');
                    out.flush();
                }
            } catch (Exception ignored) {
                // Client is expected to abort the exchange once the deadline expires.
            }
        });
        server.start();
        try (HttpLlmClient client = clientFor(server)) {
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
        try (HttpLlmClient client = clientFor(server)) {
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
        try (HttpLlmClient client = clientFor(server)) {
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
        java.util.concurrent.atomic.AtomicReference<String> seenUri = new java.util.concurrent.atomic.AtomicReference<>();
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
        try (HttpLlmClient client = new HttpLlmClient(props)) {
            LlmResponse response = client.chat("sys", "usr", Duration.ofSeconds(5));
            assertThat(response.content()).isEqualTo("{\"ok\":true}");
            assertThat(seenUri.get()).isEqualTo("/v1/chat/completions?api-version=2026-01");
        } finally {
            server.stop(0);
        }
    }

    private static HttpLlmClient clientFor(HttpServer server) {
        AssistantLlmProperties props = new AssistantLlmProperties();
        props.setApiKey("sk-test");
        props.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        props.setConnectTimeoutSeconds(5);
        props.setReadTimeoutSeconds(10);
        return new HttpLlmClient(props);
    }
}
