package io.github.xiaotang.novartc.server.hermes.llm;

/**
 * 非流式模型消息。
 */
public record Message(Role role, String content) {
    public enum Role {
        SYSTEM, USER, ASSISTANT;

        public String wireValue() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }
}
