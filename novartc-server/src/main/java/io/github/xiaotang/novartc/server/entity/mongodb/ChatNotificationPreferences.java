package io.github.xiaotang.novartc.server.entity.mongodb;

import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.MongoId;

import java.util.Set;

@Document(collection = "chat_notification_preferences")
public record ChatNotificationPreferences(@MongoId String userId, Set<String> mutedChatIds) {
}
