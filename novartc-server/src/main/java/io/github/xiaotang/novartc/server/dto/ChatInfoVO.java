package io.github.xiaotang.novartc.server.dto;

import lombok.Data;

import java.time.Instant;
import java.util.List;

/**
 * Created on 2026/3/20 11:33
 *
 * @author tangj
 * @description
 */
@Data
public class ChatInfoVO {

    private String chatType;
    private String chatId;
    private String title;
    private String targetUserId;
    private String targetUserNum;
    private String groupId;
    private String groupNum;
    private String role;
    private Boolean muteAll;
    private String muteUntil;
    private String avatarUrl;
    private Boolean online;
    private Integer memberCount;
    private Integer onlineCount;
    private String lastMessage;
    private String lastMessageType;
    private String lastChatSeq;
    private Instant lastMessageTime;
    private Integer unreadCount;
    private boolean muted;
    private boolean pinned;
    private List<String> unreadMentionMessageIds = List.of();
}
