package io.github.xiaotang.novartc.server.service;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * 从首次入库的快照恢复普通聊天帧，不重新展开提及或生成新编号。
 */
@Component
@RequiredArgsConstructor
class DispatchMessageAssembler {
    private final MinioUrlResolver urls;

    ChatMessage.MsgBody assemble(IMMessage row) {
        ChatMessage.MessageType type = ChatMessage.MessageType.valueOf(row.getMessageType());
        ChatMessage.MsgBody.Builder frame = ChatMessage.MsgBody.newBuilder()
                .setMessageId(row.getMessageId()).setMessageType(type)
                .setClientMessageId(StringUtils.defaultString(row.getClientMessageId()))
                .setReplyMessageId(StringUtils.defaultString(row.getReplyMessageId()))
                .setForwardMessageId(StringUtils.defaultString(row.getForwardMessageId()))
                .setTimestamp(row.getClientTime() == null ? 0 : row.getClientTime().toEpochMilli())
                .setSender(ChatMessage.User.newBuilder().setUserId(row.getSenderId())
                        .setUsername(StringUtils.defaultString(row.getSenderName()))
                        .setAvatarUrl(StringUtils.defaultString(urls.resolve(row.getSenderAvatarUrl()))));
        if (Boolean.TRUE.equals(row.getIsGroup())) {
            frame.setIsGroup(true).setGroupChatInfo(ChatMessage.GroupChatInfo.newBuilder()
                    .setChatId(row.getChatId()).setGroupId(row.getGroupId()));
        } else {
            frame.setSingleChatInfo(ChatMessage.SingleChatInfo.newBuilder().setChatId(row.getChatId())
                    .setUser1Id(row.getSenderId()).setUser2Id(row.getTargetUserId()));
        }
        JsonNode content = JacksonUtil.toObject(row.getContentJson(), JsonNode.class);
        if (row.getMentionUserIds() != null) frame.addAllMentionUserIds(row.getMentionUserIds());
        frame.setMentionAll(Boolean.TRUE.equals(row.getMentionAll()));
        for (JsonNode span : content.path("mentionSpans")) {
            frame.addMentionSpans(ChatMessage.MentionSpan.newBuilder().setStart(span.required("start").asInt())
                    .setLength(span.required("length").asInt()).setUserId(span.path("userId").asText(""))
                    .setAll(span.path("all").asBoolean()));
        }
        switch (type) {
            case TEXT -> frame.getTextContentBuilder().setText(content.required("text").asText());
            case IMAGE -> frame.setImageContent(image(content));
            case TEXT_AND_IMAGE -> frame.getTextAndImageContentBuilder().setImageContent(image(content))
                    .getTextContentBuilder().setText(content.required("text").asText());
            case FILE -> frame.getFileContentBuilder().setFileUrl(content.required("fileUrl").asText())
                    .setFileName(content.required("fileName").asText()).setFileSize(content.required("fileSize").asLong())
                    .setContentType(content.required("contentType").asText());
            case VIDEO -> frame.getVideoContentBuilder().setVideoUrl(content.required("videoUrl").asText())
                    .setFileName(content.required("fileName").asText()).setFileSize(content.required("fileSize").asLong());
            case AUDIO -> frame.getAudioContentBuilder().setAudioUrl(content.required("audioUrl").asText())
                    .setFileName(content.required("fileName").asText()).setFileSize(content.required("fileSize").asLong())
                    .setDurationSeconds(content.required("durationSeconds").asLong());
            default -> throw new IllegalStateException("非普通聊天消息");
        }
        return urls.resolveMessageAttachments(frame.build());
    }

    private ChatMessage.ImageContent image(JsonNode content) {
        return ChatMessage.ImageContent.newBuilder().setImageUrl(content.required("imageUrl").asText())
                .setImageDescription(content.required("imageDescription").asText()).build();
    }
}
