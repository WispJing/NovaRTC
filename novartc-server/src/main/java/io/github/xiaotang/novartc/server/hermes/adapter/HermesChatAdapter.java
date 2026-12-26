package io.github.xiaotang.novartc.server.hermes.adapter;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaotang.novartc.server.admin.service.RiskControlService;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.hermes.control.HermesAccessService;
import io.github.xiaotang.novartc.server.hermes.wake.HermesTextPolicy;
import io.github.xiaotang.novartc.server.mapper.ImGroupChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImUserMapper;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.service.MessagePersistenceService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * IM 端口适配：不调用面向当前登录人的历史接口，不读取 ThreadLocal 身份。
 */
@Component
@RequiredArgsConstructor
public class HermesChatAdapter {
    private final HermesProperties properties;
    private final HermesAccessService access;
    private final HermesTextPolicy texts;
    private final IMMessageRepository messages;
    private final ImGroupChatMapper groups;
    private final ImUserMapper users;
    private final RiskControlService risk;
    private final MessagePersistenceService persistence;
    private final ChatDispatchService dispatch;

    public IMMessage find(String messageId) {
        return messages.findByMessageId(messageId);
    }

    public boolean valid(IMMessage message) {
        return message != null && Boolean.TRUE.equals(message.getIsGroup())
                && !Boolean.TRUE.equals(message.getRecalled()) && "TEXT".equals(message.getMessageType())
                && StringUtils.isNotBlank(message.getMessageText()) && access.policy(message.getChatId()) != null
                && StringUtils.equals(access.groupId(message.getChatId()), message.getGroupId())
                && access.member(message.getChatId(), message.getSenderId())
                && !properties.getBotId().equals(message.getSenderId())
                && !properties.getAutomatedUserIds().contains(message.getSenderId());
    }

    public List<IMMessage> history(IMMessage boundary) {
        List<IMMessage> result = new ArrayList<>();
        int limit = properties.getRuntime().getContextMessages();
        List<IMMessage> rows = messages.findHistory(boundary.getChatId(), boundary.getChatSeq() + 1, limit);
        int chars = 0;
        // 每次历史读取单独创建作用域，按实际 chatId 隔离，不复用于发送校验。
        java.util.Map<String, HermesAccessService.MembershipCheck> membership = new java.util.HashMap<>();
        for (IMMessage row : rows) {
            if (Boolean.TRUE.equals(row.getRecalled()) || !"TEXT".equals(row.getMessageType())
                    || StringUtils.isBlank(row.getMessageText()) || texts.sensitive(row.getMessageText())) continue;
            if (!row.getSenderId().equals(properties.getBotId())
                    && !membership.computeIfAbsent(row.getChatId(), access::membershipCheck).member(row.getSenderId()))
                continue;
            if (properties.getAutomatedUserIds().contains(row.getSenderId())) continue;
            int remaining = properties.getRuntime().getContextChars() - chars;
            if (remaining <= 0) break;
            if (row.getMessageText().length() > remaining) {
                // 不修改仓库实体，避免截断后被其他流程写回。
                IMMessage copy = new IMMessage();
                copy.setMessageId(row.getMessageId());
                copy.setSenderId(row.getSenderId());
                copy.setMessageText(row.getMessageText().substring(0, remaining));
                result.add(copy);
                break;
            }
            chars += row.getMessageText().length();
            result.add(row);
        }
        Collections.reverse(result);
        return result;
    }

    public boolean hasNewerHuman(String chatId, long afterSeq) {
        return messages.exists(Query.query(Criteria.where("chat_id").is(chatId).and("chat_seq").gt(afterSeq)
                .and("sender_id").ne(properties.getBotId()).and("message_type").is("TEXT").and("recalled").ne(true)));
    }

    public String context(List<IMMessage> rows) {
        StringBuilder out = new StringBuilder();
        for (IMMessage row : rows) {
            // 只用稳定身份，不将客户端自报昵称作为事实归属。
            out.append("用户[").append(row.getSenderId()).append("]: ")
                    .append(texts.redact(row.getMessageText())).append('\n');
        }
        return out.toString();
    }

    public boolean canSpeak(String chatId) {
        if (access.policy(chatId) == null) return false;
        ImGroupChat group = group(chatId);
        if (group == null) return false;
        // 保留身份绝不与真实账号共用。无需创建 MySQL 用户即可发普通文本快照。
        ImUser collision = users.selectById(properties.getBotId());
        if (collision != null) return false;
        ChatMessage.MsgBody probe = frame(group, "");
        return StringUtils.isBlank(risk.validateSendMessage(properties.getBotId(), probe));
    }

    public ChatMessage.MsgBody send(String chatId, String windowId, String text, BooleanSupplier valid) {
        ImGroupChat group = group(chatId);
        if (group == null || !canSpeak(chatId) || !texts.safeReply(text)) return null;
        String stableId = "hermes-" + digest(properties.getEnvironment() + ":" + properties.getBotId()
                + ":" + chatId + ":" + windowId);
        if (!valid.getAsBoolean()) return null;
        ChatMessage.MsgBody stored = persistence.persistHermes(frame(group, text), properties.getBotId(), stableId);
        // 持久化自身可能阻塞，完成后还需重新fence；失败则抹去未投递内容，避免历史泄露。
        if (!valid.getAsBoolean()) {
            IMMessage canceled = messages.findByMessageId(stored.getMessageId());
            if (canceled != null) {
                canceled.setRecalled(true);
                canceled.setMessageText("");
                canceled.setContentJson("{}");
                messages.save(canceled);
            }
            return null;
        }
        // ChatDispatchService 当前没有端到端投递确认；不伪称已送达所有成员。
        dispatch.dispatch(stored);
        return stored;
    }

    private ImGroupChat group(String chatId) {
        return groups.selectOne(new LambdaQueryWrapper<ImGroupChat>().eq(ImGroupChat::getChatId, chatId)
                .eq(ImGroupChat::getIsDeleted, false).last("limit 1"));
    }

    private ChatMessage.MsgBody frame(ImGroupChat group, String text) {
        return ChatMessage.MsgBody.newBuilder().setMessageType(ChatMessage.MessageType.TEXT).setIsGroup(true)
                .setTimestamp(Instant.now().toEpochMilli())
                .setSender(ChatMessage.User.newBuilder().setUserId(properties.getBotId())
                        .setUsername(properties.getName()).setAvatarUrl(properties.getAvatarUrl()))
                .setGroupChatInfo(ChatMessage.GroupChatInfo.newBuilder().setChatId(group.getChatId()).setGroupId(group.getId()))
                .setTextContent(ChatMessage.TextContent.newBuilder().setText(text)).build();
    }

    public static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
}
