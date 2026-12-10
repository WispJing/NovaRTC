package io.github.xiaotang.novartc.server.repository.mongodb;

import io.github.xiaotang.novartc.server.entity.mongodb.ChatNotificationPreferences;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.UpdateDefinition;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatNotificationPreferencesRepositoryTest {
    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private final ChatNotificationPreferencesRepository repository = new ChatNotificationPreferencesRepository(mongoTemplate);

    @Test
    void addsOrRemovesOnlyInTheCurrentUsersDocumentAndReturnsItsActualState() {
        when(mongoTemplate.findAndModify(any(Query.class), any(UpdateDefinition.class),
                any(FindAndModifyOptions.class), eq(ChatNotificationPreferences.class)))
                .thenAnswer(invocation -> {
                    Query query = invocation.getArgument(0);
                    UpdateDefinition update = invocation.getArgument(1);
                    FindAndModifyOptions options = invocation.getArgument(2);
                    assertThat(query.getQueryObject()).containsOnlyKeys("_id").containsEntry("_id", "user-1");
                    assertThat(options.isReturnNew()).isTrue();
                    if (options.isUpsert()) {
                        assertThat(update.getUpdateObject().get("$addToSet", org.bson.Document.class))
                                .containsEntry("mutedChatIds", "chat-1");
                        return new ChatNotificationPreferences("user-1", Set.of("chat-1", "chat-2"));
                    }
                    assertThat(update.getUpdateObject().get("$pull", org.bson.Document.class))
                            .containsEntry("mutedChatIds", "chat-1");
                    return new ChatNotificationPreferences("user-1", Set.of("chat-2"));
                });

        assertThat(repository.setMuted("user-1", "chat-1", true)).isTrue();
        assertThat(repository.setMuted("user-1", "chat-1", false)).isFalse();
    }

    @Test
    void loadsOnlyTheRequestedAccountAndDefaultsToNoMutedChats() {
        when(mongoTemplate.findById("user-1", ChatNotificationPreferences.class))
                .thenReturn(new ChatNotificationPreferences("user-1", Set.of("chat-1")));
        when(mongoTemplate.findAndModify(argThat(query -> "user-2".equals(query.getQueryObject().get("_id"))),
                any(UpdateDefinition.class), argThat(options -> !options.isUpsert()), eq(ChatNotificationPreferences.class)))
                .thenReturn(null);

        assertThat(repository.findMutedChatIds("user-1")).containsExactly("chat-1");
        assertThat(repository.findMutedChatIds("user-2")).isEmpty();
        assertThat(repository.setMuted("user-2", "chat-1", false)).isFalse();
    }
}
