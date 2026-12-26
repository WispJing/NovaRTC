package io.github.xiaotang.novartc.server.entity.mongodb;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.MongoId;

import java.time.Instant;
import java.util.List;

/**
 * @author Tang_J on 2025/3/2 1:34
 * @Description TODO
 **/
@Data
@Document(collection = MessageFields.COLLECTION)
@CompoundIndexes({
        @CompoundIndex(name = MessageFields.CHAT_SEQ_INDEX,
                def = "{'" + MessageFields.CHAT_ID + "': 1, '" + MessageFields.CHAT_SEQ + "': -1}"),
        @CompoundIndex(name = MessageFields.MESSAGE_ID_INDEX, def = "{'" + MessageFields.MESSAGE_ID + "': 1}", unique = true)
})
public class IMMessage {
    @MongoId
    private String id;
    @Field(MessageFields.MESSAGE_ID)
    private String messageId;
    @Field(MessageFields.CHAT_SEQ)
    private long chatSeq;
    @Field(MessageFields.CHAT_ID)
    private String chatId;
    @Field(MessageFields.SENDER_ID)
    private String senderId;
    @Field(MessageFields.SENDER_NAME)
    private String senderName;
    @Field(MessageFields.SENDER_AVATAR_URL)
    private String senderAvatarUrl;
    @Field(MessageFields.TARGET_USER_ID)
    private String targetUserId;
    @Field(MessageFields.GROUP_ID)
    private String groupId;
    @Field(MessageFields.IS_GROUP)
    private Boolean isGroup;
    @Field(MessageFields.MESSAGE_TYPE)
    private String messageType;
    @Field(MessageFields.MESSAGE_TEXT)
    private String messageText;
    @Field(MessageFields.CONTENT_JSON)
    private String contentJson;
    @Field(MessageFields.SERVER_TIME)
    private Instant serverTime;
    @Field(MessageFields.CLIENT_TIME)
    private Instant clientTime;
    @Field(MessageFields.CHAT_TYPE)
    private Integer chatType;
    @Field(MessageFields.REQUEST_FINGERPRINT)
    private String requestFingerprint;
    @Field(MessageFields.CLIENT_MESSAGE_ID)
    private String clientMessageId;
    @Field(MessageFields.REPLY_MESSAGE_ID)
    private String replyMessageId;
    @Field(MessageFields.FORWARD_MESSAGE_ID)
    private String forwardMessageId;
    @Field(MessageFields.MENTION_USER_IDS)
    private List<String> mentionUserIds;
    @Field(MessageFields.MENTION_ALL)
    private Boolean mentionAll;
    @Field(MessageFields.RECALLED)
    private Boolean recalled;

    @JsonIgnore
    @Field(MessageFields.DELIVERY)
    private Delivery delivery;

    @JsonIgnore
    @Field(MessageFields.DELIVERY_DEVICES)
    private List<String> deliveryDevices;

    /**
     * 账号首次成功确认的登录会话摘要，不存令牌，不作为其他设备的同步进度。
     */
    public record Delivery(Instant confirmedAt, String sessionHash, String batchId) {
    }

    @JsonIgnore
    @Field(DispatchFields.DISPATCH)
    private Dispatch dispatch;

    /**
     * 只记录调度元数据，正文和附件复用同一文档的持久化快照。
     */
    public record Dispatch(DispatchStatus status, int attempts, Instant nextRetryAt, Instant leaseUntil,
                           String leaseOwner, long leaseVersion, String lastError) {
        public static Dispatch pending(Instant now) {
            // 留给入库回显和即时分发的窗口；进程退出后不依赖内存事件恢复。
            return new Dispatch(DispatchStatus.PENDING, 0, now.plusSeconds(3), null, null, 0, null);
        }
    }
}
