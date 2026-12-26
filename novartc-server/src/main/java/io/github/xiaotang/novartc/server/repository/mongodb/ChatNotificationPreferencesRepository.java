package io.github.xiaotang.novartc.server.repository.mongodb;

import io.github.xiaotang.novartc.server.entity.mongodb.ChatNotificationPreferences;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

/**
 * 当前账号的会话免打扰和置顶偏好。
 */
@Repository
@RequiredArgsConstructor
public class ChatNotificationPreferencesRepository {
    private final MongoTemplate mongoTemplate;

    public ChatNotificationPreferences findByUserId(String userId) {
        var preferences = mongoTemplate.findById(userId, ChatNotificationPreferences.class);
        return preferences == null ? new ChatNotificationPreferences(userId, null, null) : preferences;
    }

    public boolean setMuted(String userId, String chatId, boolean muted) {
        var saved = updatePreference(userId, chatId, "mutedChatIds", muted);
        return saved != null && saved.mutedChatIds().contains(chatId);
    }

    public boolean setPinned(String userId, String chatId, boolean pinned) {
        var saved = updatePreference(userId, chatId, "pinnedChatIds", pinned);
        return saved != null && saved.pinnedChatIds().contains(chatId);
    }

    private ChatNotificationPreferences updatePreference(String userId, String chatId, String field, boolean enabled) {
        Query query = Query.query(Criteria.where("_id").is(userId));
        Update update = enabled ? new Update().addToSet(field, chatId) : new Update().pull(field, chatId);
        return mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().upsert(enabled).returnNew(true), ChatNotificationPreferences.class);
    }
}
