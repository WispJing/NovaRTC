package io.github.xiaotang.novartc.server.repository.mongodb.impl;

import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.proto.ChatProtocol;
import io.github.xiaotang.novartc.server.repository.mongodb.BaseMongoDaoIMpl;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import org.bson.Document;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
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

import static io.github.xiaotang.novartc.server.entity.mongodb.MessageFields.*;

/**
 * Created on 2026/3/24 10:20
 *
 * @author tangj
 * @description
 */
@Repository
public class IMMessageRepositoryImpl extends BaseMongoDaoIMpl<IMMessage> implements IMMessageRepository {
    private static final String LATEST_MESSAGE_ALIAS = "latest_message";
    // 分区可被客户端重建；限制单条消息的设备摘要数量，避免文档无限增长。
    private static final int MAX_DELIVERY_DEVICES = 64;

    protected IMMessageRepositoryImpl() {
        super(IMMessage.class);
    }

    @Override
    public List<IMMessage> findSendResults(String chatId, String senderId, List<String> documentIds) {
        Query query = Query.query(Criteria.where(DOCUMENT_ID).in(documentIds)
                .and(CHAT_ID).is(chatId).and(SENDER_ID).is(senderId));
        query.fields().include(CLIENT_MESSAGE_ID, MESSAGE_ID, CHAT_SEQ, RECALLED);
        return find(query);
    }

    @Override
    public List<IMMessage> findHistory(String chatId, Long beforeChatSeq, int limit) {
        Criteria criteria = Criteria.where(CHAT_ID).is(chatId);
        if (beforeChatSeq != null) {
            criteria = criteria.and(CHAT_SEQ).lt(beforeChatSeq);
        }

        Query query = Query.query(criteria)
                .with(Sort.by(Sort.Direction.DESC, CHAT_SEQ))
                .limit(limit);

        return find(query);
    }

    @Override
    public List<IMMessage> findAfter(String chatId, long afterChatSeq, int limit) {
        Criteria criteria = Criteria.where(CHAT_ID).is(chatId).and(CHAT_SEQ).gt(afterChatSeq);
        return find(Query.query(criteria).with(Sort.by(Sort.Direction.ASC, CHAT_SEQ)).limit(limit));
    }

    @Override
    public long countThrough(String chatId, long throughChatSeq) {
        Criteria criteria = Criteria.where(CHAT_ID).is(chatId).and(CHAT_SEQ).gt(0L).lte(throughChatSeq);
        return mongoTemplate.count(Query.query(criteria), IMMessage.class);
    }

    @Override
    public Map<String, IMMessage> findLatestByChatIds(List<String> chatIds) {
        if (chatIds == null || chatIds.isEmpty()) {
            return Map.of();
        }

        Aggregation aggregation = Aggregation.newAggregation(
                Aggregation.match(Criteria.where(CHAT_ID).in(chatIds)),
                Aggregation.sort(Sort.by(
                        Sort.Order.asc(CHAT_ID),
                        Sort.Order.desc(CHAT_SEQ)
                )),
                Aggregation.group(CHAT_ID).first(Aggregation.ROOT).as(LATEST_MESSAGE_ALIAS),
                Aggregation.replaceRoot(LATEST_MESSAGE_ALIAS)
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
        Criteria criteria = Criteria.where(CHAT_ID).is(chatId).and(SENDER_ID).ne(currentUserId);
        if (throughChatSeq != null) criteria = criteria.and(CHAT_SEQ).lte(throughChatSeq);
        Query query = Query.query(criteria);
        query.fields().include(MESSAGE_ID);
        return find(query).stream()
                .map(IMMessage::getMessageId)
                .filter(messageId -> messageId != null && !messageId.isBlank())
                .toList();
    }

    @Override
    public void forEachOtherUserMessageIdBatch(String chatId, String currentUserId, Long throughChatSeq,
                                               int batchSize, Consumer<List<String>> consumer) {
        if (batchSize <= 0) throw new IllegalArgumentException("batchSize must be positive");
        Criteria criteria = Criteria.where(CHAT_ID).is(chatId).and(SENDER_ID).ne(currentUserId);
        if (throughChatSeq != null) criteria = criteria.and(CHAT_SEQ).lte(throughChatSeq);
        Query query = Query.query(criteria).cursorBatchSize(batchSize);
        query.fields().include(MESSAGE_ID);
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

        return findMessageIdsByChat(Criteria.where(CHAT_ID).in(chatIds).and(SENDER_ID).ne(currentUserId));
    }

    @Override
    public Map<String, List<String>> findMentionMessageIdsByChatIds(List<String> groupChatIds, String currentUserId) {
        if (groupChatIds.isEmpty()) {
            return Map.of();
        }
        return findMessageIdsByChat(Criteria.where(MENTION_USER_IDS).is(currentUserId)
                .and(CHAT_ID).in(groupChatIds)
                .and(IS_GROUP).is(true)
                .and(SENDER_ID).ne(currentUserId)
                .and(RECALLED).ne(true));
    }

    private Map<String, List<String>> findMessageIdsByChat(Criteria criteria) {
        Query query = Query.query(criteria);
        query.fields().include(CHAT_ID).include(MESSAGE_ID).exclude(DOCUMENT_ID);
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
        query.fields().include(MESSAGE_ID).include(SENDER_ID);
        return find(query);
    }

    @Override
    public List<String> confirmDelivery(String chatId, String senderId, String recipientId,
                                        List<String> messageIds, IMMessage.Delivery delivery, String deviceHash) {
        Query pending = messagesInChat(chatId, messageIds).addCriteria(Criteria.where(IS_GROUP).is(false)
                .and(SENDER_ID).is(senderId).and(TARGET_USER_ID).is(recipientId)
                .and(MESSAGE_TYPE).in(ChatProtocol.BODY_TYPE_NAMES)
                .and(RECALLED).ne(true));
        // 单文档原子追加本设备，同时保留账号第一次确认。旧端只参与账号聚合。
        Document fields = new Document(DELIVERY, new Document("$ifNull", List.of(
                "$" + DELIVERY, mongoTemplate.getConverter().convertToMongoType(delivery))));
        if (deviceHash == null) {
            pending.addCriteria(Criteria.where(DELIVERY).is(null));
        } else {
            pending.addCriteria(Criteria.where(DELIVERY_DEVICES).ne(deviceHash));
            Document previous = new Document("$ifNull", List.of("$" + DELIVERY_DEVICES, List.of()));
            Document appended = new Document("$concatArrays", List.of(previous, List.of(deviceHash)));
            fields.append(DELIVERY_DEVICES, new Document("$slice", List.of(appended, -MAX_DELIVERY_DEVICES)));
        }
        var result = mongoTemplate.execute(IMMessage.class, collection -> collection.updateMany(
                pending.getQueryObject(), List.of(new Document("$set", fields))));
        if (result.getModifiedCount() == 0) return List.of();

        // 后续设备也会修改文档，但只有写入账号首次批次号的请求可以通知发送方。
        Query changed = messagesInChat(chatId, messageIds).addCriteria(Criteria.where(DELIVERY_BATCH_ID)
                .is(delivery.batchId()).and(RECALLED).ne(true));
        changed.fields().include(MESSAGE_ID).exclude(DOCUMENT_ID);
        return find(changed).stream().map(IMMessage::getMessageId).toList();
    }

    @Override
    public Map<String, IMMessage> findReplySources(String chatId, List<String> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        Query query = messagesInChat(chatId, messageIds);
        query.fields().include(CHAT_ID).include(MESSAGE_ID).include(RECALLED)
                .include(SENDER_ID).include(SENDER_NAME).include(MESSAGE_TYPE).include(MESSAGE_TEXT);
        return find(query).stream().collect(Collectors.toMap(IMMessage::getMessageId, Function.identity(),
                (first, ignored) -> first));
    }

    private Query messagesInChat(String chatId, List<String> messageIds) {
        return Query.query(Criteria.where(CHAT_ID).is(chatId).and(MESSAGE_ID).in(messageIds));
    }

    @Override
    public IMMessage findByMessageId(String messageId) {
        return findOne(Query.query(Criteria.where(MESSAGE_ID).is(messageId)));
    }

    @Override
    public IMMessage findDeliveryRoute(String messageId) {
        Query query = Query.query(Criteria.where(MESSAGE_ID).is(messageId));
        query.fields().include(RECALLED, MESSAGE_TYPE, SENDER_ID, IS_GROUP, CHAT_ID, GROUP_ID, TARGET_USER_ID);
        return findOne(query);
    }
}
