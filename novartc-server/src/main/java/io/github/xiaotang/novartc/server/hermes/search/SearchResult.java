package io.github.xiaotang.novartc.server.hermes.search;

/**
 * id 为本轮证据编号，仅可引用本轮实际返回的 URL；content 是不可信数据。
 */
public record SearchResult(String id, String title, String url, String content) {
}
