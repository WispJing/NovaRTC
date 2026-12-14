package io.github.xiaotang.novartc.server.repository.mongodb.impl;

import com.mongodb.MongoBulkWriteException;
import io.github.xiaotang.novartc.server.entity.mongodb.IMReadStatus;
import io.github.xiaotang.novartc.server.repository.mongodb.BaseMongoDaoIMpl;
import io.github.xiaotang.novartc.server.repository.mongodb.IMReadStatusRepository;
import org.springframework.data.mongodb.BulkOperationException;
import org.springframework.data.mongodb.core.BulkOperations;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Created on 2026/3/24 12:01
 *
 * @author tangj
 * @description
 */
@Repository
public class IMReadStatusRepositoryImpl extends BaseMongoDaoIMpl<IMReadStatus> implements IMReadStatusRepository {

    private static final int MESSAGE_ID_BATCH_SIZE = 1000;

    protected IMReadStatusRepositoryImpl() {
        super(IMReadStatus.class);
    }

    @Override
    public List<String> upsertReadStatuses(String userId, List<String> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) return List.of();
        List<String> inserted = new ArrayList<>();
        for (int start = 0; start < messageIds.size(); start += MESSAGE_ID_BATCH_SIZE) {
            List<String> batch = messageIds.subList(start, Math.min(start + MESSAGE_ID_BATCH_SIZE, messageIds.size()));
            Set<String> existing = findReadMessageIds(userId, batch);
            List<String> missing = batch.stream().filter(id -> !existing.contains(id)).distinct().toList();
            if (missing.isEmpty()) continue;
            // A competing upsert can win the same deterministic _id; retry once, without hiding other errors.
            for (int attempt = 0; ; attempt++) {
                BulkOperations bulk = mongoTemplate.bulkOps(BulkOperations.BulkMode.UNORDERED, IMReadStatus.class);
                Instant now = Instant.now();
                for (String messageId : missing) {
                    String key = userId.length() + ":" + userId + messageId;
                    String id = "read:" + UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
                    bulk.upsert(Query.query(Criteria.where("_id").is(id)), new Update()
                            .setOnInsert("read_status_id", id)
                            .setOnInsert("message_id", messageId)
                            .setOnInsert("user_id", userId)
                            .setOnInsert("read_at", now));
                }
                try {
                    bulk.execute().getUpserts().forEach(item -> inserted.add(missing.get(item.getIndex())));
                    break;
                } catch (BulkOperationException ex) {
                    if (attempt != 0 || !(ex.getCause() instanceof MongoBulkWriteException cause)
                            || cause.getWriteConcernError() != null || cause.getWriteErrors().isEmpty()
                            || cause.getWriteErrors().stream().anyMatch(error -> error.getCode() != 11000)) {
                        throw ex;
                    }
                    // 无序批写可能部分成功；重试只会匹配已插入的记录，须保留首次成功的索引。
                    cause.getWriteResult().getUpserts().forEach(item -> inserted.add(missing.get(item.getIndex())));
                }
            }
        }
        return inserted;
    }

    @Override
    public Set<String> findReadMessageIds(String userId, List<String> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return Set.of();
        }

        Set<String> result = new LinkedHashSet<>();
        for (int start = 0; start < messageIds.size(); start += MESSAGE_ID_BATCH_SIZE) {
            int end = Math.min(start + MESSAGE_ID_BATCH_SIZE, messageIds.size());
            Query query = Query.query(Criteria.where("user_id").is(userId)
                    .and("message_id").in(messageIds.subList(start, end)));
            find(query).stream()
                    .map(IMReadStatus::getMessage_id)
                    .forEach(result::add);
        }
        return result;
    }
}
