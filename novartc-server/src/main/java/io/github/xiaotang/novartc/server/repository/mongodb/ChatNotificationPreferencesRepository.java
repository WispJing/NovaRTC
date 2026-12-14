package io.github.xiaotang.novartc.server.repository.mongodb;

import io.github.xiaotang.novartc.server.entity.mongodb.ChatNotificationPreferences;
import lombok.RequiredArgsConstructor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.util.Set;

/** 当前账号的会话免打扰偏好。 */
@Repository
@RequiredArgsConstructor
public class ChatNotificationPreferencesRepository {
    private final String mutedChatIdsField = "mutedChatIds";

    private final MongoTemplate mongoTemplate;

    public Set<String> findMutedChatIds(String userId) {
        return mutedChatIds(mongoTemplate.findById(userId, ChatNotificationPreferences.class));
    }

    public boolean setMuted(String userId, String chatId, boolean muted) {
        Query query = Query.query(Criteria.where("_id").is(userId));
        Update update = muted ? new Update().addToSet(mutedChatIdsField, chatId)
                : new Update().pull(mutedChatIdsField, chatId);
        ChatNotificationPreferences preferences = mongoTemplate.findAndModify(query, update,
                FindAndModifyOptions.options().upsert(muted).returnNew(true), ChatNotificationPreferences.class);
        return mutedChatIds(preferences).contains(chatId);
    }

    private Set<String> mutedChatIds(ChatNotificationPreferences preferences) {
        return preferences == null || preferences.mutedChatIds() == null ? Set.of() : preferences.mutedChatIds();
    }
}
