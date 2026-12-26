package io.github.xiaotang.novartc.server.hermes.llm;

/**
 * 供应商未提供用量时使用 0，不从回复长度猜测 token。
 */
public record Completion(String content, long inputTokens, long outputTokens) {
}
