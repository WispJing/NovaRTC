package io.github.xiaotang.novartc.server.hermes.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;

/**
 * 私有薄适配器客户端：禁用时零联网；失败向上抛出，由业务决定降级/删除失败闭锁。
 */
@Component
@RequiredArgsConstructor
public class Mem0MemoryClient implements MemoryPort {
    private final HermesProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Override
    public List<Entry> search(Scope scope, String query, int limit, long deadlineEpochMs) {
        if (!enabled()) return List.of();
        int topK = Math.max(1, Math.min(50, properties.getMemory().getTopK()));
        return entries(call("search", scope, Map.of("query", clipped(query), "limit", Math.max(1, Math.min(limit, topK))), deadlineEpochMs));
    }

    @Override
    public void add(Scope scope, String messageId, String speakerId, String text, long deadlineEpochMs) {
        if (!enabled()) return;
        add(scope, messageId, speakerId, text, generation(scope, deadlineEpochMs), deadlineEpochMs);
    }

    @Override
    public String generation(Scope scope, long deadlineEpochMs) {
        if (!enabled()) return "disabled";
        String value = call("generation", scope, Map.of(), deadlineEpochMs).path("generation").asText();
        if (value.isBlank()) throw new MemoryException("Missing memory generation");
        return value;
    }

    @Override
    public void add(Scope scope, String messageId, String speakerId, String text, String expectedGeneration, long deadlineEpochMs) {
        if (!enabled()) return;
        call("add", scope, Map.of("messageId", messageId, "speakerId", speakerId, "text", clipped(text),
                "expectedGeneration", expectedGeneration), deadlineEpochMs);
    }

    @Override
    public List<Entry> list(Scope scope, String speakerId, long deadlineEpochMs) {
        if (!enabled()) return List.of();
        List<Entry> values = entries(call("list", scope, Map.of("speakerId", speakerId), deadlineEpochMs));
        if (values.stream().anyMatch(entry -> !speakerId.equals(entry.speakerId()))) {
            throw new MemoryException("Unexpected speaker in memory response");
        }
        return values;
    }

    @Override
    public void deleteSpeaker(Scope scope, String speakerId, long deadlineEpochMs) {
        if (enabled()) call("delete-speaker", scope, Map.of("speakerId", speakerId), deadlineEpochMs);
    }

    @Override
    public void clear(Scope scope, long deadlineEpochMs) {
        if (enabled()) call("clear", scope, Map.of(), deadlineEpochMs);
    }

    @Override
    public void invalidateSource(Scope scope, String messageId, long deadlineEpochMs) {
        if (enabled()) call("invalidate-source", scope, Map.of("messageId", messageId), deadlineEpochMs);
    }

    @Override
    public void setOptOut(Scope scope, String speakerId, boolean optedOut, long deadlineEpochMs) {
        if (enabled()) call("opt-out", scope, Map.of("speakerId", speakerId, "optedOut", optedOut), deadlineEpochMs);
    }

    @Override
    public boolean isOptedOut(Scope scope, String speakerId, long deadlineEpochMs) {
        if (!enabled()) return true;
        JsonNode result = call("opt-out/status", scope, Map.of("speakerId", speakerId), deadlineEpochMs);
        if (!result.path("optedOut").isBoolean()) throw new MemoryException("Invalid preference response");
        return result.path("optedOut").booleanValue();
    }

    private boolean enabled() {
        return properties.getMemory().isEnabled();
    }

    private String clipped(String text) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Memory text is empty");
        return text.substring(0, Math.min(text.length(), Math.max(1, Math.min(4000, properties.getMemory().getMaxChars()))));
    }

    private List<Entry> entries(JsonNode result) {
        if (!result.path("entries").isArray()) throw new MemoryException("Invalid memory entries response");
        List<Entry> entries = new ArrayList<>();
        int remaining = Math.max(1, properties.getMemory().getMaxChars());
        for (JsonNode node : result.path("entries")) {
            if (remaining <= 0) break;
            List<String> sources = new ArrayList<>();
            node.path("sourceMessageIds").forEach(source -> sources.add(source.asText()));
            String text = node.path("text").asText();
            if (sources.isEmpty() || text.isBlank() || node.path("speakerId").asText().isBlank()) continue;
            text = text.substring(0, Math.min(text.length(), remaining));
            remaining -= text.length();
            entries.add(new Entry(node.path("id").asText(), text, node.path("speakerId").asText(), List.copyOf(sources)));
        }
        return List.copyOf(entries);
    }

    private JsonNode call(String endpoint, Scope scope, Map<String, Object> fields, long deadline) {
        CompletableFuture<JsonNode> pending = null;
        CompletableFuture<HttpResponse<byte[]>> transport = null;
        try {
            long millis = Math.min(deadline - System.currentTimeMillis(),
                    Math.max(1L, properties.getMemory().getTimeoutSeconds()) * 1000L);
            if (millis <= 0) throw new MemoryException("Memory deadline expired");
            String base = properties.getMemory().getBaseUrl();
            URI uri = URI.create(base.replaceAll("/+$", "") + "/v1/" + endpoint);
            if (!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw new MemoryException("Invalid memory service URL");
            }
            String apiKey = properties.getMemory().getApiKey();
            if (apiKey == null || apiKey.isBlank()) throw new MemoryException("Memory API key is missing");
            Map<String, Object> body = new LinkedHashMap<>(fields);
            body.put("scope", scope);
            body.put("deadlineEpochMs", deadline);
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(Duration.ofMillis(millis))
                    .header("Authorization", "Bearer " + apiKey).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(body))).build();
            // Bound streamed response allocation; HttpRequest timeout covers receipt of the full body.
            transport = http.sendAsync(request, ignored -> new BoundedBodySubscriber());
            pending = transport.thenApply(response -> {
                try {
                    byte[] bytes = response.body();
                    if (response.statusCode() / 100 != 2) {
                        // Never include provider bodies, memory text or bearer tokens in exceptions/logs.
                        throw new MemoryException("Memory HTTP " + response.statusCode() + "; no automatic retry");
                    }
                    return objectMapper.readTree(bytes);
                } catch (java.io.IOException e) {
                    throw new MemoryException("Cannot read memory response");
                }
            });
            return pending.get(millis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MemoryException("Memory request interrupted");
        } catch (MemoryException e) {
            throw e;
        } catch (Exception e) {
            throw new MemoryException("Memory unavailable or timed out; no automatic retry");
        } finally {
            if (pending != null && !pending.isDone()) pending.cancel(true);
            if (transport != null && !transport.isDone()) transport.cancel(true);
        }
    }

    private static final class BoundedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription value) {
            subscription = value;
            value.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> items) {
            for (ByteBuffer item : items) {
                if ((long) buffer.size() + item.remaining() > 1_048_576) {
                    subscription.cancel();
                    body.completeExceptionally(new MemoryException("Memory response too large"));
                    return;
                }
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                buffer.writeBytes(bytes);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable error) {
            body.completeExceptionally(error);
        }

        @Override
        public void onComplete() {
            body.complete(buffer.toByteArray());
        }
    }

    public static class MemoryException extends RuntimeException {
        public MemoryException(String message) {
            super(message);
        }
    }
}
