package io.github.xiaotang.novartc.server.repository.mongodb.impl;

import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.repository.mongodb.BaseMongoDaoIMpl;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Created on 2026/3/24 10:20
 *
 * @author tangj
 * @description
 */
@Repository
public class IMMessageRepositoryImpl extends BaseMongoDaoIMpl<IMMessage> implements IMMessageRepository {

    protected IMMessageRepositoryImpl() {
        super(IMMessage.class);
    }

    @Override
    public List<IMMessage> findSendResults(String chatId, String senderId, List<String> documentIds) {
        Query query = Query.query(Criteria.where("_id").in(documentIds)
                .and("chat_id").is(chatId).and("sender_id").is(senderId));
        query.fields().include("client_message_id", "message_id", "chat_seq", "recalled");
        return find(query);
    }

    @Override
    public List<IMMessage> findHistory(String chatId, Long beforeChatSeq, int limit) {
        Criteria criteria = Criteria.where("chat_id").is(chatId);
        if (beforeChatSeq != null) {
            criteria = criteria.and("chat_seq").lt(beforeChatSeq);
        }

        Query query = Query.query(criteria)
                .with(Sort.by(Sort.Direction.DESC, "chat_seq"))
                .limit(limit);

        return find(query);
    }

    @Override
    public List<IMMessage> findAfter(String chatId, long afterChatSeq, int limit) {
        Criteria criteria = Criteria.where("chat_id").is(chatId).and("chat_seq").gt(afterChatSeq);
        return find(Query.query(criteria).with(Sort.by(Sort.Direction.ASC, "chat_seq")).limit(limit));
    }

    @Override
    public Map<String, IMMessage> findLatestByChatIds(List<String> chatIds) {
        if (chatIds == null || chatIds.isEmpty()) {
            return Map.of();
        }

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(Criteria.where("chat_id").in(chatIds)),
                Aggregation.sort(Sort.by(
                        Sort.Order.asc("chat_id"),
                        Sort.Order.desc("chat_seq")
                )),
                Aggregation.group("chat_id").first(Aggregation.ROOT).as("latest_message"),
                Aggregation.replaceRoot("latest_message")
        );
        return aggregate(aggregation, IMMessage.class).stream()
                .filter(message -> message.getChatId() != null)
                .collect(Collectors.toMap(
                        IMMessage::getChatId,
                        Function.identity(),
                        (first, ignored) -> first,
                        LinkedHashMap::new
                ));
    }

    @Override
    public List<String> findOtherUserMessageIds(String chatId, String currentUserId, Long throughChatSeq) {
        Criteria criteria = Criteria.where("chat_id").is(chatId).and("sender_id").ne(currentUserId);
        if (throughChatSeq != null) criteria = criteria.and("chat_seq").lte(throughChatSeq);
        Query query = Query.query(criteria);
        query.fields().include("message_id");
        return find(query).stream()
                .map(IMMessage::getMessageId)
                .filter(messageId -> messageId != null && !messageId.isBlank())
                .toList();
    }

    @Override
    public void forEachOtherUserMessageIdBatch(String chatId, String currentUserId, Long throughChatSeq,
                                               int batchSize, Consumer<List<String>> consumer) {
        if (batchSize <= 0) throw new IllegalArgumentException("batchSize must be positive");
        Criteria criteria = Criteria.where("chat_id").is(chatId).and("sender_id").ne(currentUserId);
        if (throughChatSeq != null) criteria = criteria.and("chat_seq").lte(throughChatSeq);
        Query query = Query.query(criteria).cursorBatchSize(batchSize);
        query.fields().include("message_id");
        try (Stream<IMMessage> stream = mongoTemplate.stream(query, IMMessage.class)) {
            Iterator<IMMessage> cursor = stream.iterator();
            List<String> batch = new ArrayList<>(batchSize);
            while (cursor.hasNext()) {
                String messageId = cursor.next().getMessageId();
                if (messageId == null || messageId.isBlank()) continue;
                batch.add(messageId);
                if (batch.size() == batchSize) {
                    consumer.accept(batch);
                    batch = new ArrayList<>(batchSize);
                }
            }
            if (!batch.isEmpty()) consumer.accept(batch);
        }
    }

    @Override
    public Map<String, List<String>> findOtherUserMessageIdsByChatIds(List<String> chatIds,
                                                                        String currentUserId) {
        if (chatIds == null || chatIds.isEmpty()) {
            return Map.of();
        }

        return findMessageIdsByChat(Criteria.where("chat_id").in(chatIds).and("sender_id").ne(currentUserId));
    }

    @Override
    public Map<String, List<String>> findMentionMessageIdsByChatIds(List<String> groupChatIds, String currentUserId) {
        if (groupChatIds.isEmpty()) {
            return Map.of();
        }
        return findMessageIdsByChat(Criteria.where("mention_user_ids").is(currentUserId)
                .and("chat_id").in(groupChatIds)
                .and("is_group").is(true)
                .and("sender_id").ne(currentUserId)
                .and("recalled").ne(true));
    }

    private Map<String, List<String>> findMessageIdsByChat(Criteria criteria) {
        Query query = Query.query(criteria);
        query.fields().include("chat_id").include("message_id").exclude("_id");
        return find(query).stream()
                .filter(message -> message.getChatId() != null && message.getMessageId() != null
                        && !message.getMessageId().isBlank())
                .collect(Collectors.groupingBy(
                        IMMessage::getChatId,
                        LinkedHashMap::new,
                        Collectors.mapping(IMMessage::getMessageId, Collectors.toList())
                ));
    }

    @Override
    public List<IMMessage> findByChatIdAndMessageIds(String chatId, List<String> messageIds) {
        Query query = messagesInChat(chatId, messageIds);
        query.fields().include("message_id").include("sender_id");
        return find(query);
    }

    @Override
    public List<String> confirmDelivery(String chatId, String senderId, String recipientId,
                                        List<String> messageIds, IMMessage.Delivery delivery) {
        // 每个文档原子判定路由、撤回与首个 ACK；并发设备不能覆盖先前的确认时间。
        Query pending = messagesInChat(chatId, messageIds).addCriteria(Criteria.where("is_group").is(false)
                .and("sender_id").is(senderId).and("target_user_id").is(recipientId)
                .and("message_type").in("TEXT", "IMAGE", "TEXT_AND_IMAGE", "FILE", "VIDEO", "AUDIO")
                .and("recalled").ne(true).and("delivery").is(null));
        if (update(pending, new Update().set("delivery", delivery)) == 0) return List.of();

        // updateMulti 只返回数量，以批次标识回查实际变更项，避免通知重复或无权确认的 ID。
        Query changed = messagesInChat(chatId, messageIds).addCriteria(Criteria.where("delivery.batchId")
                .is(delivery.batchId()).and("recalled").ne(true));
        changed.fields().include("message_id").exclude("_id");
        return find(changed).stream().map(IMMessage::getMessageId).toList();
    }

    @Override
    public Map<String, IMMessage> findReplySources(String chatId, List<String> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        Query query = messagesInChat(chatId, messageIds);
        query.fields().include("chat_id").include("message_id").include("recalled")
                .include("sender_id").include("sender_name").include("message_type").include("message_text");
        return find(query).stream().collect(Collectors.toMap(IMMessage::getMessageId, Function.identity(),
                (first, ignored) -> first));
    }

    private Query messagesInChat(String chatId, List<String> messageIds) {
        return Query.query(Criteria.where("chat_id").is(chatId).and("message_id").in(messageIds));
    }

    @Override
    public IMMessage findByMessageId(String messageId) {
        return findOne(Query.query(Criteria.where("message_id").is(messageId)));
    }

    @Override
    public IMMessage findDeliveryRoute(String messageId) {
        Query query = Query.query(Criteria.where("message_id").is(messageId));
        query.fields().include("recalled", "message_type", "sender_id", "is_group", "chat_id", "group_id", "target_user_id");
        return findOne(query);
    }
}
