package io.github.xiaotang.novartc.server.hermes.llm;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 只接受唯一完整 JSON 对象/数组或单个 JSON 围栏，拒绝前后说明、重复键与多值。 */
public final class JsonOutput {
    private static final int MAX_CHARS = 1_000_000;
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private JsonOutput() {
    }

    public static JsonNode parse(String content) {
        if (content == null || content.length() > MAX_CHARS) {
            throw new IllegalArgumentException("Invalid JSON output");
        }
        String value = content.strip();
        if (value.startsWith("```")) {
            int lineEnd = value.indexOf('\n');
            if (lineEnd < 0 || !value.endsWith("```")) {
                throw new IllegalArgumentException("Invalid JSON output");
            }
            String label = value.substring(3, lineEnd).strip();
            if (!label.isEmpty() && !label.equalsIgnoreCase("json")) {
                throw new IllegalArgumentException("Invalid JSON output");
            }
            value = value.substring(lineEnd + 1, value.length() - 3).strip();
        }
        try {
            JsonNode node = MAPPER.readTree(value);
            if (node == null || !(node.isObject() || node.isArray())) {
                throw new IllegalArgumentException("Invalid JSON output");
            }
            return node;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid JSON output");
        }
    }
}
