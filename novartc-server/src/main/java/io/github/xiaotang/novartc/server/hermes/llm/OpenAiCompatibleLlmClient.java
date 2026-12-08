package io.github.xiaotang.novartc.server.hermes.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties.ModelProfile;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

import static io.github.xiaotang.novartc.server.hermes.llm.ProviderException.Category;

/** 非流式 OpenAI chat/completions 兼容端口；每档独立 endpoint/key/model，不自动重试。 */
@Component
public class OpenAiCompatibleLlmClient implements LlmClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> ROLES = Set.of("system", "user", "assistant");
    private final HermesProperties properties;
    private final ProviderHttp http;

    @Autowired
    public OpenAiCompatibleLlmClient(HermesProperties properties) {
        this(properties, new ProviderHttp());
    }

    public OpenAiCompatibleLlmClient(HermesProperties properties, ProviderHttp http) {
        this.properties = properties;
        this.http = http;
    }

    @Override
    public Completion chat(ModelProfile profile, List<Message> messages, long deadlineEpochMs) {
        if (!properties.isEnabled()) {
            throw new ProviderException(Category.DISABLED);
        }
        if (deadlineEpochMs <= System.currentTimeMillis()) {
            throw new ProviderException(Category.DEADLINE);
        }
        try {
            HermesProperties.validateProfile(profile);
        } catch (IllegalStateException e) {
            throw new ProviderException(Category.CONFIGURATION);
        }
        if (messages == null || messages.isEmpty() || messages.size() > 200) {
            throw new ProviderException(Category.INVALID_REQUEST);
        }
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("model", profile.getModel());
        payload.put("max_tokens", profile.getMaxTokens());
        payload.put("stream", false);
        if (profile.getTemperature() != null) {
            payload.put("temperature", profile.getTemperature());
        }
        if (profile.isJsonMode()) {
            payload.putObject("response_format").put("type", "json_object");
        }
        ArrayNode array = payload.putArray("messages");
        int totalChars = 0;
        for (Message message : messages) {
            if (message == null || message.role() == null || !ROLES.contains(message.role())
                    || message.content() == null || message.content().length() > 200000 - totalChars) {
                throw new ProviderException(Category.INVALID_REQUEST);
            }
            totalChars += message.content().length();
            array.addObject().put("role", message.role()).put("content", message.content());
        }
        JsonNode response = http.post(profile.getEndpoint(), profile.getApiKey(), payload,
                profile.getTimeoutSeconds(), deadlineEpochMs);
        JsonNode choices = response.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new ProviderException(Category.INVALID_RESPONSE);
        }
        JsonNode choice = choices.get(0);
        JsonNode content = choice.path("message").path("content");
        String finishReason = choice.path("finish_reason").asText("");
        if (!content.isTextual() || content.textValue().isBlank() || finishReason.equals("length")
                || finishReason.equals("content_filter") || choice.path("message").hasNonNull("refusal")) {
            throw new ProviderException(Category.INVALID_RESPONSE);
        }
        JsonNode usage = response.path("usage");
        return new Completion(content.textValue(), tokens(usage, "prompt_tokens", "input_tokens"),
                tokens(usage, "completion_tokens", "output_tokens"));
    }

    private long tokens(JsonNode usage, String preferred, String fallback) {
        JsonNode value = usage.has(preferred) ? usage.path(preferred) : usage.path(fallback);
        return value.isIntegralNumber() && value.canConvertToLong() ? Math.max(0, value.longValue()) : 0;
    }
}
