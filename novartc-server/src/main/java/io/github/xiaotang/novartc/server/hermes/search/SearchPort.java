package io.github.xiaotang.novartc.server.hermes.search;

import java.util.List;

public interface SearchPort {
    /**
     * query 由上游脱敏，仅含公共主题；缓存与预算由调用方管理。
     */
    List<SearchResult> search(String query, long deadlineEpochMs);
}
