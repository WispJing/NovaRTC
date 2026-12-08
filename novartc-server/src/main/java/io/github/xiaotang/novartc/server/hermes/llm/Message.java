package io.github.xiaotang.novartc.server.hermes.llm;

/** 非流式模型消息。 */
public record Message(String role, String content) {
}
