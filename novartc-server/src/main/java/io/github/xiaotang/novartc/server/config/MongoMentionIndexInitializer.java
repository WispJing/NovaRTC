package io.github.xiaotang.novartc.server.config;

import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Component;

/**
 * 仅索引含提及目标的消息，供会话列表按账号查询。
 */
@Component
@RequiredArgsConstructor
public class MongoMentionIndexInitializer {
    private static final Logger logger = LoggerFactory.getLogger(MongoMentionIndexInitializer.class);
    private final MongoTemplate mongoTemplate;

    @PostConstruct
    public void ensureMentionIndex() {
        try {
            mongoTemplate.indexOps(IMMessage.class).ensureIndex(new Index()
                    .on("mention_user_ids", Sort.Direction.ASC)
                    .on("chat_id", Sort.Direction.ASC)
                    .partial(PartialIndexFilter.of(Criteria.where("mention_user_ids").exists(true)))
                    .named("idx_mention_user_chat"));
        } catch (Exception e) {
            logger.warn("MongoDB 群提及索引初始化失败: idx_mention_user_chat", e);
        }
    }
}
