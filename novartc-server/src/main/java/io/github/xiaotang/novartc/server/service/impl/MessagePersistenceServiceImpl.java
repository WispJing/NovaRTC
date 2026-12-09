package io.github.xiaotang.novartc.server.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.entity.mysql.ImFriend;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import io.github.xiaotang.novartc.server.entity.mysql.ImSingleChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.mapper.ImFriendMapper;
import io.github.xiaotang.novartc.server.mapper.ImGroupChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImGroupMemberMapper;
import io.github.xiaotang.novartc.server.mapper.ImSingleChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImUserMapper;
import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.common.util.MessageIdUtil;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.service.ChatSeqService;
import io.github.xiaotang.novartc.server.service.MessagePersistenceService;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.dao.DuplicateKeyException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 消息持久化服务实现，负责写入消息存储并补全服务端生成字段。
 */
@Service
@RequiredArgsConstructor
public class MessagePersistenceServiceImpl implements MessagePersistenceService {
    private final IMMessageRepository imMessageRepository;
    private final ChatSeqService chatSeqService;
    private final MessageIdUtil messageIdUtil;
    private final MinioUrlResolver minioUrlResolver;
    private final ImSingleChatMapper singleChats;
    private final ImGroupChatMapper groups;
    private final ImGroupMemberMapper groupMembers;
    private final ImFriendMapper friends;
    private final ImUserMapper users;

    /**
     * 持久化消息并返回补全消息编号、发送人等信息后的消息体。
     */
    @Override
    public ChatMessage.MsgBody persist(ChatMessage.MsgBody message, String authenticatedUserId) {
        return persistOnce(message, authenticatedUserId).message();
    }

    @Override
    public PersistResult persistOnce(ChatMessage.MsgBody message, String authenticatedUserId) {
        validateSend(message, authenticatedUserId);
        String key = message.getClientMessageId();
        if (!key.isEmpty() && !key.matches("[A-Za-z0-9_-]{1,128}")) {
            throw new ApplicationException("无效的客户端消息标识");
        }
        String id = key.isEmpty() ? null : "client-" + hash((authenticatedUserId + "\n" + key).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        // 不信任客户端声明的服务器 ID 或发送者展示信息；其余请求内容必须完全一致。
        ChatMessage.MsgBody canonical = message.toBuilder().clearMessageId().clearClientMessageId()
                .setSender(ChatMessage.User.newBuilder().setUserId(authenticatedUserId)).build();
        String fingerprint = hash(canonical.toByteArray());
        IMMessage existing = id == null ? null : imMessageRepository.findById(id);
        if (existing == null) {
            validateReferences(message, authenticatedUserId);
            String messageId = String.valueOf(messageIdUtil.nextId());
            ChatMessage.MsgBody persisted = rebuildMessage(message, authenticatedUserId, messageId);
            IMMessage entity = toEntity(persisted, chatSeqService.nextSeq(resolveChatId(message)), Instant.now());
            if (id != null) {
                entity.setId(id);
                entity.setRequestFingerprint(fingerprint);
                entity.setClientMessageId(key);
            }
            try {
                imMessageRepository.insert(entity);
                return new PersistResult(persisted, true);
            } catch (DuplicateKeyException duplicate) {
                existing = id == null ? null : imMessageRepository.findById(id);
                if (existing == null) throw duplicate;
            }
        }
        if (!authenticatedUserId.equals(existing.getSenderId()) || !fingerprint.equals(existing.getRequestFingerprint())) {
            throw new ApplicationException("客户端消息标识与原请求冲突");
        }
        // 撤回记录保留原文，只向发送者返回不含内容的撤回确认。
        if (Boolean.TRUE.equals(existing.getRecalled())) {
            return new PersistResult(message.toBuilder().setMessageId(existing.getMessageId())
                    .setSender(ChatMessage.User.newBuilder().setUserId(authenticatedUserId))
                    .setMessageType(ChatMessage.MessageType.RECALL)
                    .setRecallContent(ChatMessage.RecallContent.newBuilder()
                            .setRecallMessageId(existing.getMessageId()).setOperatorId(authenticatedUserId))
                    .build(), false);
        }
        // 重试回执使用首次持久化的发送者资料，而不是可能已变化的重试请求资料。
        ChatMessage.User originalSender = ChatMessage.User.newBuilder()
                .setUserId(existing.getSenderId())
                .setUsername(StringUtils.defaultString(existing.getSenderName()))
                .setAvatarUrl(StringUtils.defaultString(minioUrlResolver.resolve(existing.getSenderAvatarUrl())))
                .build();
        return new PersistResult(message.toBuilder().setMessageId(existing.getMessageId())
                .setSender(originalSender).build(), false);
    }

    private String hash(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public ChatMessage.MsgBody persistHermes(ChatMessage.MsgBody message, String botId, String stableMessageId) {
        if (!stableMessageId.matches("hermes-[a-f0-9]{64}") || !message.getIsGroup()
                || message.getMessageType() != ChatMessage.MessageType.TEXT) {
            throw new ApplicationException("无效的 Hermes 出站消息");
        }
        validateGroup(message, null);
        IMMessage existing = imMessageRepository.findById(stableMessageId);
        if (existing == null) {
            ChatMessage.MsgBody rebuilt = rebuildMessage(message, botId, stableMessageId);
            IMMessage entity = toEntity(rebuilt, chatSeqService.nextSeq(resolveChatId(message)), Instant.now());
            entity.setId(stableMessageId);
            try {
                imMessageRepository.insert(entity);
                existing = entity;
            } catch (DuplicateKeyException duplicate) {
                // Mongo _id 唯一性不依赖自动创建注解索引；并发重试始终读第一次内容。
                existing = imMessageRepository.findById(stableMessageId);
                if (existing == null) throw duplicate;
            }
        }
        if (Boolean.TRUE.equals(existing.getRecalled())) throw new ApplicationException("Hermes 回复任务已取消");
        if (!botId.equals(existing.getSenderId()) || !resolveChatId(message).equals(existing.getChatId())) {
            throw new ApplicationException("Hermes 幂等键作用域冲突");
        }
        return message.toBuilder().setMessageId(existing.getMessageId())
                .setTimestamp(existing.getServerTime().toEpochMilli())
                .setSender(ChatMessage.User.newBuilder().setUserId(existing.getSenderId())
                        .setUsername(StringUtils.defaultString(existing.getSenderName()))
                        .setAvatarUrl(StringUtils.defaultString(minioUrlResolver.resolve(existing.getSenderAvatarUrl()))))
                .setTextContent(ChatMessage.TextContent.newBuilder().setText(StringUtils.defaultString(existing.getMessageText())))
                .build();
    }

    private IMMessage toEntity(ChatMessage.MsgBody message, long chatSeq, Instant serverTime) {
        IMMessage imMessage = new IMMessage();
        imMessage.setMessageId(message.getMessageId());
        imMessage.setChatSeq(chatSeq);
        imMessage.setChatId(resolveChatId(message));
        imMessage.setSenderId(message.getSender().getUserId());
        imMessage.setSenderName(message.getSender().getUsername());
        imMessage.setSenderAvatarUrl(minioUrlResolver.messageObjectKey(message.getSender().getAvatarUrl()));
        imMessage.setIsGroup(message.getIsGroup());
        imMessage.setMessageType(message.getMessageType().name());
        imMessage.setReplyMessageId(StringUtils.defaultIfBlank(message.getReplyMessageId(), null));
        imMessage.setForwardMessageId(StringUtils.defaultIfBlank(message.getForwardMessageId(), null));
        imMessage.setMessageText(extractMessageText(message));
        imMessage.setContentJson(JacksonUtil.toJson(buildContentMap(message)));
        imMessage.setServerTime(serverTime);
        imMessage.setClientTime(resolveClientTime(message));
        imMessage.setChatType(message.getIsGroup() ? 2 : 1);

        if (message.getIsGroup()) {
            imMessage.setGroupId(message.getGroupChatInfo().getGroupId());
        } else {
            imMessage.setTargetUserId(resolveTargetUserId(message));
        }
        return imMessage;
    }

    private ChatMessage.MsgBody rebuildMessage(ChatMessage.MsgBody message,
                                               String authenticatedUserId,
                                               String messageId) {
        ChatMessage.User sender;
        if (messageId.startsWith("hermes-")) {
            // Hermes 使用服务端保留机器人身份，不存在对应的普通用户记录。
            sender = message.getSender().toBuilder().setUserId(authenticatedUserId).build();
        } else {
            ImUser user = users.selectById(authenticatedUserId);
            if (user == null || Boolean.TRUE.equals(user.getIsDeleted())) {
                throw new ApplicationException("发送人身份无效");
            }
            sender = ChatMessage.User.newBuilder().setUserId(authenticatedUserId)
                    .setUsername(StringUtils.defaultString(user.getUsername()))
                    .setAvatarUrl(StringUtils.defaultString(minioUrlResolver.resolve(user.getAvatarUrl())))
                    .build();
        }

        return message.toBuilder()
                .setMessageId(messageId)
                .setSender(sender)
                .build();
    }

    private void validateSend(ChatMessage.MsgBody message, String userId) {
        if (StringUtils.isBlank(userId)) {
            throw new ApplicationException("发送人身份无效");
        }
        if (message.getIsGroup()) {
            validateGroup(message, userId);
            return;
        }
        if (!message.hasSingleChatInfo() || message.hasGroupChatInfo()) {
            throw new ApplicationException("单聊会话信息无效");
        }
        ChatMessage.SingleChatInfo info = message.getSingleChatInfo();
        if (StringUtils.isBlank(info.getChatId()) || !StringUtils.equals(userId, info.getUser1Id())
                || StringUtils.isBlank(info.getUser2Id()) || StringUtils.equals(userId, info.getUser2Id())) {
            throw new ApplicationException("单聊发送人或目标无效");
        }
        ImSingleChat chat = singleChats.selectOne(new LambdaQueryWrapper<ImSingleChat>()
                .eq(ImSingleChat::getChatId, info.getChatId()).eq(ImSingleChat::getIsDeleted, false)
                .last("limit 1"));
        if (chat == null || !((StringUtils.equals(chat.getUser1Id(), userId)
                && StringUtils.equals(chat.getUser2Id(), info.getUser2Id()))
                || (StringUtils.equals(chat.getUser2Id(), userId)
                && StringUtils.equals(chat.getUser1Id(), info.getUser2Id())))) {
            throw new ApplicationException("单聊会话与目标不匹配");
        }
        if (friends.selectCount(new LambdaQueryWrapper<ImFriend>()
                .eq(ImFriend::getUserId, userId).eq(ImFriend::getFriendId, info.getUser2Id())
                .eq(ImFriend::getIsDeleted, false)) == 0) {
            throw new ApplicationException("只能向好友发送消息");
        }
    }

    private void validateReferences(ChatMessage.MsgBody message, String userId) {
        String replyId = message.getReplyMessageId();
        String forwardId = message.getForwardMessageId();
        if (!replyId.isEmpty()) {
            IMMessage reply = visibleSource(replyId, userId);
            if (!StringUtils.equals(reply.getChatId(), resolveChatId(message))) {
                throw new ApplicationException("只能引用当前会话的消息");
            }
        }
        if (!forwardId.isEmpty()) {
            IMMessage source = visibleSource(forwardId, userId);
            // 附件撤回会删除原对象；没有独立副本或原子引用管理前不能共享转发。
            if (message.getMessageType() != ChatMessage.MessageType.TEXT
                    || !StringUtils.equals(source.getMessageType(), message.getMessageType().name())
                    || !StringUtils.equals(message.getMessageType().name() + "_CONTENT", message.getContentCase().name())
                    || StringUtils.isBlank(source.getContentJson())) {
                throw new ApplicationException("不支持转发该消息");
            }
            Map<?, ?> original = JacksonUtil.toObject(source.getContentJson(), Map.class);
            Map<?, ?> submitted = JacksonUtil.toObject(JacksonUtil.toJson(buildContentMap(message)), Map.class);
            if (original == null || submitted == null || !matchesForwardContent(original, submitted)) {
                throw new ApplicationException("转发内容与原消息不一致");
            }
        }
    }

    private boolean matchesForwardContent(Map<?, ?> original, Map<?, ?> submitted) {
        for (Map.Entry<?, ?> entry : submitted.entrySet()) {
            String key = (String) entry.getKey();
            Object expected = original.get(key);
            Object actual = entry.getValue();
            // 旧消息可能缺少 proto3 的可选描述、大小等默认值。
            if (expected == null && !key.endsWith("Url")) {
                expected = actual instanceof Number ? 0 : "";
            }
            if (key.endsWith("Url") && expected instanceof String url) {
                expected = minioUrlResolver.messageObjectKey(url);
            }
            if (expected instanceof Number left && actual instanceof Number right) {
                if (left.longValue() != right.longValue()) return false;
            } else if (!java.util.Objects.equals(expected, actual)) {
                return false;
            }
        }
        return true;
    }

    private IMMessage visibleSource(String messageId, String userId) {
        IMMessage source = imMessageRepository.findByMessageId(messageId);
        if (source == null || Boolean.TRUE.equals(source.getRecalled())) {
            throw new ApplicationException("来源消息不存在或不可用");
        }
        boolean allowed;
        if (Boolean.TRUE.equals(source.getIsGroup())) {
            ImGroupChat group = groups.selectById(source.getGroupId());
            allowed = group != null && !Boolean.TRUE.equals(group.getIsDeleted())
                    && StringUtils.equals(group.getChatId(), source.getChatId())
                    && groupMembers.selectCount(new LambdaQueryWrapper<ImGroupMember>()
                    .eq(ImGroupMember::getGroupId, source.getGroupId()).eq(ImGroupMember::getUserId, userId)
                    .eq(ImGroupMember::getIsDeleted, false)) > 0;
        } else {
            allowed = singleChats.selectCount(new LambdaQueryWrapper<ImSingleChat>()
                    .eq(ImSingleChat::getChatId, source.getChatId()).eq(ImSingleChat::getIsDeleted, false)
                    .and(w -> w.eq(ImSingleChat::getUser1Id, userId).or().eq(ImSingleChat::getUser2Id, userId))) > 0;
        }
        if (!allowed) throw new ApplicationException("无权访问来源消息");
        return source;
    }

    /** Hermes 使用保留机器人身份，群映射仍须验证；普通发送另验证实际群成员。 */
    private void validateGroup(ChatMessage.MsgBody message, String userId) {
        if (!message.hasGroupChatInfo() || message.hasSingleChatInfo()
                || StringUtils.isBlank(message.getGroupChatInfo().getChatId())
                || StringUtils.isBlank(message.getGroupChatInfo().getGroupId())) {
            throw new ApplicationException("群聊会话信息无效");
        }
        ChatMessage.GroupChatInfo info = message.getGroupChatInfo();
        ImGroupChat group = groups.selectById(info.getGroupId());
        if (group == null || Boolean.TRUE.equals(group.getIsDeleted())
                || !StringUtils.equals(group.getChatId(), info.getChatId())) {
            throw new ApplicationException("群聊会话与目标不匹配");
        }
        if (userId != null && groupMembers.selectCount(new LambdaQueryWrapper<ImGroupMember>()
                .eq(ImGroupMember::getGroupId, group.getId()).eq(ImGroupMember::getUserId, userId)
                .eq(ImGroupMember::getIsDeleted, false)) == 0) {
            throw new ApplicationException("非群成员不能发送消息");
        }
    }

    private Instant resolveClientTime(ChatMessage.MsgBody message) {
        if (message.getTimestamp() <= 0) {
            return null;
        }
        return Instant.ofEpochMilli(message.getTimestamp());
    }

    private String resolveChatId(ChatMessage.MsgBody message) {
        String chatId = message.getIsGroup()
                ? message.getGroupChatInfo().getChatId()
                : message.getSingleChatInfo().getChatId();
        if (StringUtils.isBlank(chatId)) {
            throw new ApplicationException("会话标识不能为空");
        }
        return chatId;
    }

    private String resolveTargetUserId(ChatMessage.MsgBody message) {
        String senderId = message.getSender().getUserId();
        String user1Id = message.getSingleChatInfo().getUser1Id();
        String user2Id = message.getSingleChatInfo().getUser2Id();
        if (StringUtils.equals(senderId, user1Id)) {
            return user2Id;
        }
        return user1Id;
    }

    private String extractMessageText(ChatMessage.MsgBody message) {
        return switch (message.getContentCase()) {
            case TEXT_CONTENT -> message.getTextContent().getText();
            case TEXT_AND_IMAGE_CONTENT -> message.getTextAndImageContent().getTextContent().getText();
            default -> null;
        };
    }

    private Map<String, Object> buildContentMap(ChatMessage.MsgBody message) {
        Map<String, Object> content = new LinkedHashMap<>();
        switch (message.getContentCase()) {
            case TEXT_CONTENT -> content.put("text", message.getTextContent().getText());
            case IMAGE_CONTENT -> {
                content.put("imageUrl", minioUrlResolver.messageObjectKey(message.getImageContent().getImageUrl()));
                content.put("imageDescription", message.getImageContent().getImageDescription());
            }
            case TEXT_AND_IMAGE_CONTENT -> {
                content.put("text", message.getTextAndImageContent().getTextContent().getText());
                content.put("imageUrl", minioUrlResolver.messageObjectKey(message.getTextAndImageContent().getImageContent().getImageUrl()));
                content.put("imageDescription", message.getTextAndImageContent().getImageContent().getImageDescription());
            }
            case FILE_CONTENT -> {
                content.put("fileUrl", minioUrlResolver.messageObjectKey(message.getFileContent().getFileUrl()));
                content.put("fileName", message.getFileContent().getFileName());
                content.put("fileSize", message.getFileContent().getFileSize());
                content.put("contentType", message.getFileContent().getContentType());
            }
            case VIDEO_CONTENT -> {
                content.put("videoUrl", minioUrlResolver.messageObjectKey(message.getVideoContent().getVideoUrl()));
                content.put("fileName", message.getVideoContent().getFileName());
                content.put("fileSize", message.getVideoContent().getFileSize());
            }
            case AUDIO_CONTENT -> {
                content.put("audioUrl", minioUrlResolver.messageObjectKey(message.getAudioContent().getAudioUrl()));
                content.put("fileName", message.getAudioContent().getFileName());
                content.put("fileSize", message.getAudioContent().getFileSize());
                content.put("durationSeconds", message.getAudioContent().getDurationSeconds());
            }
            default -> {
            }
        }
        return content;
    }
}
