package io.github.xiaotang.novartc.server.queue.rocketmq;

import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.server.mapper.SocialEventMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.*;
import org.apache.rocketmq.common.message.Message;
import org.apache.rocketmq.common.message.MessageExt;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.*;
import static org.apache.rocketmq.client.producer.LocalTransactionState.*;

/**
 * 在已有 Spring 事务内预发送；数据库连接和事务提交始终留在原线程。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = MQ_PREFIX, name = MQ_ENABLED, havingValue = "true")
public class SocialTransactionProducer implements TransactionListener {
    private final TransactionMQProducer producer = new TransactionMQProducer(PRODUCER_GROUP);
    private final SocialEventMapper mapper;

    public SocialTransactionProducer(@Value(MQ_SERVER) String server, SocialEventMapper mapper) {
        this.mapper = mapper;
        producer.setNamesrvAddr(server);
        producer.setTransactionListener(this);
    }

    @PostConstruct
    void start() throws Exception {
        producer.start();
    }

    @PreDestroy
    void stop() {
        producer.shutdown();
    }

    private static final class Confirmation implements TransactionSynchronization {
        final CompletableFuture<Void> prepared = new CompletableFuture<>();
        final CompletableFuture<LocalTransactionState> decision = new CompletableFuture<>();

        @Override
        public void afterCompletion(int status) {
            decision.complete(switch (status) {
                case STATUS_COMMITTED -> COMMIT_MESSAGE;
                case STATUS_ROLLED_BACK -> ROLLBACK_MESSAGE;
                default -> UNKNOW;
            });
        }
    }

    public void prepare(List<String> ids) {
        Confirmation confirmation = new Confirmation();
        TransactionSynchronizationManager.registerSynchronization(confirmation);
        Message message = new Message(TOPIC, JacksonUtil.toJson(ids).getBytes(StandardCharsets.UTF_8));
        message.setKeys(ids.getFirst());
        // SDK 的本地事务回调是同步的，不能在提交线程等待自身的 afterCompletion。
        Thread.startVirtualThread(() -> {
            try {
                TransactionSendResult result = producer.sendMessageInTransaction(message, confirmation);
                if (result.getSendStatus() != SendStatus.SEND_OK) {
                    confirmation.prepared.completeExceptionally(new IllegalStateException(PREPARE_FAILED));
                }
            } catch (Exception failure) {
                confirmation.prepared.completeExceptionally(failure);
                log.error(SEND_FAILED, ids.getFirst(), failure);
            }
        });
        confirmation.prepared.orTimeout(5, TimeUnit.SECONDS).join();
    }

    @Override
    public LocalTransactionState executeLocalTransaction(Message message, Object arg) {
        Confirmation confirmation = (Confirmation) arg;
        confirmation.prepared.complete(null);
        return confirmation.decision.completeOnTimeout(UNKNOW, 30, TimeUnit.SECONDS).join();
    }

    @Override
    public LocalTransactionState checkLocalTransaction(MessageExt message) {
        try {
            // 整批同事务入库。锁定读等待尚未提交的插入结束，避免把在途事务误判成回滚。
            String state = mapper.lockedState(ids(message)[0]);
            return QUEUED.equals(state) || SENT_STATE.equals(state) ? COMMIT_MESSAGE : ROLLBACK_MESSAGE;
        } catch (RuntimeException failure) {
            log.warn(CHECK_FAILED, message.getMsgId(), failure);
            return UNKNOW;
        }
    }

    static String[] ids(MessageExt message) {
        return JacksonUtil.toObject(new String(message.getBody(), StandardCharsets.UTF_8), String[].class);
    }
}
