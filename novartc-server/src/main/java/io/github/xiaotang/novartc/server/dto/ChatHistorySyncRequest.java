package io.github.xiaotang.novartc.server.dto;

import java.util.List;

/**
 * after 正向同步，before 反向翻页；已缓存的 ID 只用于省略不变的正文。
 */
public record ChatHistorySyncRequest(String chatId, Long afterChatSeq, Long beforeChatSeq,
                                     Integer limit, List<String> knownMessageIds, Boolean verifyPrefix) {
}
