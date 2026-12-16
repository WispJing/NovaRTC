package io.github.xiaotang.novartc.server.entity.mongodb;

import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.MongoId;

import java.util.Set;

@Document(collection = "chat_notification_preferences")
public record ChatNotificationPreferences(@MongoId String userId, Set<String> mutedChatIds, Set<String> pinnedChatIds) {
    public ChatNotificationPreferences {
        // 旧文档或首次只设置一项偏好时，另一集合可能不存在。
        mutedChatIds = mutedChatIds == null ? Set.of() : mutedChatIds;
        pinnedChatIds = pinnedChatIds == null ? Set.of() : pinnedChatIds;
    }
}
