package com.benzourry.leap.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Creates OpenAI-compatible clients from the assistant settings and lists the provider's models. */
@Component
public class AssistantModelFactory {

    private static final int MAX_MODEL_LIST_BYTES = 2 * 1024 * 1024;

    private final ObjectMapper mapper;
    private final HttpClient client;

    @Autowired
    public AssistantModelFactory(ObjectMapper mapper) {
        this(mapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build());
    }

    AssistantModelFactory(ObjectMapper mapper, HttpClient client) {
        this.mapper = mapper;
        this.client = client;
    }

    AssistantDtos.ModelSettings normalize(AssistantDtos.ModelSettings settings) {
        if (settings == null || settings.apiBaseUrl() == null || settings.model() == null
                || settings.apiKey() == null) {
            throw new IllegalArgumentException("Enter the assistant API base URL, model, and API key.");
        }

        String model = settings.model().trim();
        String apiKey = settings.apiKey().trim();
        if (model.isBlank() || apiKey.isBlank()) {
            throw new IllegalArgumentException("Enter the assistant API base URL, model, and API key.");
        }

        return new AssistantDtos.ModelSettings(normalizeBaseUrl(settings.apiBaseUrl()), model, apiKey);
    }

    /**
     * Trims the base URL, drops a trailing {@code /chat/completions}, and requires an absolute
     * HTTP(S) URL without credentials, query, or fragment.
     */
    String normalizeBaseUrl(String rawBaseUrl) {
        String baseUrl = rawBaseUrl == null ? "" : rawBaseUrl.trim().replaceAll("/+$", "");
        if (baseUrl.isBlank()) {
            throw new IllegalArgumentException("Enter the assistant API base URL, model, and API key.");
        }
        if (baseUrl.endsWith("/chat/completions")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - "/chat/completions".length());
        }

        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Enter a valid assistant API base URL.");
        }
        if (!uri.isAbsolute() || uri.getHost() == null
                || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("The assistant API base URL must be an HTTP or HTTPS URL.");
        }
        return baseUrl;
    }

    /** Fetches {@code GET {baseUrl}/models} and returns the sorted, de-duplicated model ids. */
    public List<String> listModels(AssistantDtos.ModelSettings settings) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(settings.apiBaseUrl() + "/models"))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + settings.apiKey())
                .header("Accept", "application/json")
                .GET().build();
        CompletableFuture<HttpResponse<byte[]>> pending =
                client.sendAsync(request, info -> new LimitedBodySubscriber());
        try {
            HttpResponse<byte[]> response = pending.get(20, TimeUnit.SECONDS);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "The provider could not list models (HTTP " + response.statusCode() + ").");
            }
            JsonNode root = mapper.readTree(response.body());
            JsonNode data = root == null ? null : root.get("data");
            if (data == null || !data.isArray()) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "The provider returned an unsupported model list.");
            }
            TreeSet<String> models = new TreeSet<>();
            for (JsonNode item : data) {
                JsonNode id = item.get("id");
                if (id != null && id.isTextual() && !id.textValue().isBlank()
                        && id.textValue().length() <= 200) {
                    models.add(id.textValue());
                }
            }
            return new ArrayList<>(models);
        } catch (TimeoutException e) {
            pending.cancel(true);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The provider model list timed out.", e);
        } catch (InterruptedException e) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Model lookup was interrupted.", e);
        } catch (ExecutionException | IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "The provider model list could not be loaded.", e);
        }
    }

    private static class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;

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
            for (ByteBuffer buffer : buffers) {
                bytes += buffer.remaining();
            }
            if (bytes > MAX_MODEL_LIST_BYTES) {
                subscription.cancel();
                delegate.onError(new IOException("Provider model list exceeds the size limit."));
                return;
            }
            delegate.onNext(buffers);
        }

        @Override
        public void onError(Throwable error) {
            delegate.onError(error);
        }

        @Override
        public void onComplete() {
            delegate.onComplete();
        }
    }

    ChatModel createChatModel(AssistantDtos.ModelSettings settings, String responseFormat) {
        return createChatModel(settings, responseFormat, Duration.ofMinutes(10));
    }

    /** Inline completion needs a short deadline: a slow answer is worse than no answer. */
    ChatModel createChatModel(AssistantDtos.ModelSettings settings, String responseFormat, Duration timeout) {
        return OpenAiChatModel.builder()
                .apiKey(settings.apiKey())
                .baseUrl(settings.apiBaseUrl())
                .modelName(settings.model())
                .temperature(0.0)
                .responseFormat(responseFormat)
                .timeout(timeout)
                .build();
    }

    StreamingChatModel createStreamingChatModel(AssistantDtos.ModelSettings settings) {
        return OpenAiStreamingChatModel.builder()
                .apiKey(settings.apiKey())
                .baseUrl(settings.apiBaseUrl())
                .modelName(settings.model())
                .temperature(0.0)
                .timeout(Duration.ofMinutes(10))
                .build();
    }
}
