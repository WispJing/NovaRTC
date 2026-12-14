package io.github.xiaotang.novartc.server.hermes.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static io.github.xiaotang.novartc.server.hermes.llm.ProviderException.Category;

/** 有界响应、总 deadline、禁止重定向和自动重试的供应商 HTTP 传输。 */
public final class ProviderHttp {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final JsonOutput jsonOutput = new JsonOutput();
    private final HttpClient client;

    public ProviderHttp() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    public ProviderHttp(HttpClient client) {
        this.client = client;
    }

    public JsonNode post(String endpoint, String apiKey, JsonNode payload, int timeoutSeconds,
                         long deadlineEpochMs) {
        long started = System.currentTimeMillis();
        if (deadlineEpochMs <= started) {
            throw new ProviderException(Category.DEADLINE);
        }
        long remaining = Math.min(deadlineEpochMs - started, TimeUnit.SECONDS.toMillis(timeoutSeconds));
        if (remaining <= 0) {
            throw new ProviderException(Category.CONFIGURATION);
        }
        CompletableFuture<HttpResponse<byte[]>> future = null;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                    .timeout(Duration.ofMillis(remaining))
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(MAPPER.writeValueAsBytes(payload))).build();
            long waitMillis = remaining - (System.currentTimeMillis() - started);
            if (waitMillis <= 0) {
                throw new ProviderException(Category.DEADLINE);
            }
            future = client.sendAsync(request, ignored -> new LimitedBodySubscriber());
            waitMillis = remaining - (System.currentTimeMillis() - started);
            if (waitMillis <= 0) {
                throw new ProviderException(Category.DEADLINE);
            }
            HttpResponse<byte[]> response = future.get(waitMillis, TimeUnit.MILLISECONDS);
            if (System.currentTimeMillis() >= deadlineEpochMs) {
                throw new ProviderException(Category.DEADLINE);
            }
            checkStatus(response.statusCode());
            try {
                JsonNode parsed = jsonOutput.parse(new String(response.body(), java.nio.charset.StandardCharsets.UTF_8));
                if (System.currentTimeMillis() >= deadlineEpochMs
                        || System.currentTimeMillis() - started >= remaining) {
                    throw new ProviderException(Category.DEADLINE);
                }
                return parsed;
            } catch (IllegalArgumentException e) {
                throw new ProviderException(Category.INVALID_RESPONSE);
            }
        } catch (ProviderException e) {
            throw e;
        } catch (TimeoutException e) {
            throw new ProviderException(Category.DEADLINE);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ProviderException(Category.INTERRUPTED);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof java.net.http.HttpTimeoutException) {
                throw new ProviderException(Category.DEADLINE);
            }
            if (cause instanceof ProviderException providerException) {
                throw providerException;
            }
            throw new ProviderException(Category.NETWORK);
        } catch (IllegalArgumentException e) {
            throw new ProviderException(Category.CONFIGURATION);
        } catch (Exception e) {
            throw new ProviderException(Category.NETWORK);
        } finally {
            if (future != null && !future.isDone()) {
                future.cancel(true);
            }
        }
    }

    private static void checkStatus(int status) {
        if (status >= 200 && status < 300) {
            return;
        }
        Category category = status == 401 || status == 403 ? Category.AUTHENTICATION
                : status == 429 || status == 432 || status == 433 ? Category.RATE_LIMIT
                : status >= 500 ? Category.SERVER_ERROR : Category.CLIENT_ERROR;
        throw new ProviderException(category);
    }

    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final int maxResponseBytes = 2 * 1024 * 1024;
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private int bytes;
        private boolean stopped;

        @Override
        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            delegate.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (stopped) {
                return;
            }
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > maxResponseBytes - bytes) {
                    stopped = true;
                    subscription.cancel();
                    delegate.onError(new ProviderException(Category.INVALID_RESPONSE));
                    return;
                }
                bytes += buffer.remaining();
            }
            delegate.onNext(buffers);
        }

        @Override
        public void onError(Throwable throwable) {
            if (!stopped) {
                stopped = true;
                delegate.onError(throwable);
            }
        }

        @Override
        public void onComplete() {
            if (!stopped) {
                stopped = true;
                delegate.onComplete();
            }
        }
    }
}
