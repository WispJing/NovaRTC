package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.server.dto.ChatHistoryPageVO;
import io.github.xiaotang.novartc.server.dto.ChatHistoryVO;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 组装历史消息公共字段；已读状态、引用和客户端标识由各入口按权限补充。
 */
@Component
@RequiredArgsConstructor
public class ChatHistoryAssembler {
    private final MinioUrlResolver minioUrlResolver;

    public ChatHistoryVO toRecord(IMMessage message) {
        ChatHistoryVO vo = new ChatHistoryVO();
        vo.setMessageId(message.getMessageId());
        vo.setChatSeq(message.getChatSeq());
        vo.setChatId(message.getChatId());
        vo.setIsGroup(message.getIsGroup());
        vo.setGroupId(message.getGroupId());
        vo.setTargetUserId(message.getTargetUserId());
        vo.setSenderId(message.getSenderId());
        vo.setSenderName(message.getSenderName());
        vo.setSenderAvatarUrl(minioUrlResolver.resolve(message.getSenderAvatarUrl()));
        vo.setMessageType(message.getMessageType());
        vo.setServerTime(message.getServerTime());
        vo.setClientTime(message.getClientTime());
        boolean recalled = Boolean.TRUE.equals(message.getRecalled());
        vo.setRecalled(recalled);
        // 保留持久化原文供审计，两个入口都不能返回撤回消息的正文或附件。
        if (!recalled) {
            vo.setMessageText(message.getMessageText());
            if (StringUtils.isNotBlank(message.getContentJson())) {
                Object content = JacksonUtil.toObject(message.getContentJson(), Object.class);
                vo.setContent(minioUrlResolver.resolveMessageContent(content));
            }
        }
        return vo;
    }

    public ChatHistoryPageVO toPage(String chatId, boolean hasMore, List<ChatHistoryVO> records) {
        ChatHistoryPageVO page = new ChatHistoryPageVO();
        page.setChatId(chatId);
        page.setHasMore(hasMore);
        page.setRecords(records);
        if (!records.isEmpty()) {
            page.setNextBeforeChatSeq(records.getLast().getChatSeq());
        }
        return page;
    }
}
