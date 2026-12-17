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
@Document(collection = "message")
@CompoundIndexes({
        @CompoundIndex(name = "idx_chat_seq", def = "{'chat_id': 1, 'chat_seq': -1}"),
        @CompoundIndex(name = "idx_message_id", def = "{'message_id': 1}", unique = true)
})
public class IMMessage {
    @MongoId
    private String id;
    @Field(DispatchFields.MESSAGE_ID)
    private String messageId;
    @Field("chat_seq")
    private long chatSeq;
    @Field("chat_id")
    private String chatId;
    @Field("sender_id")
    private String senderId;
    @Field("sender_name")
    private String senderName;
    @Field("sender_avatar_url")
    private String senderAvatarUrl;
    @Field("target_user_id")
    private String targetUserId;
    @Field("group_id")
    private String groupId;
    @Field("is_group")
    private Boolean isGroup;
    @Field("message_type")
    private String messageType;
    @Field("message_text")
    private String messageText;
    @Field("content_json")
    private String contentJson;
    @Field("server_time")
    private Instant serverTime;
    @Field("client_time")
    private Instant clientTime;
    @Field("chat_type")
    private Integer chatType;
    @Field("request_fingerprint")
    private String requestFingerprint;
    @Field("client_message_id")
    private String clientMessageId;
    @Field("reply_message_id")
    private String replyMessageId;
    @Field("forward_message_id")
    private String forwardMessageId;
    @Field("mention_user_ids")
    private List<String> mentionUserIds;
    @Field("mention_all")
    private Boolean mentionAll;
    @Field(DispatchFields.RECALLED)
    private Boolean recalled;

    @JsonIgnore
    @Field("delivery")
    private Delivery delivery;

    /** 单聊仅持久化首个成功确认的登录会话摘要，不存令牌，不作为其他设备的同步进度。 */
    public record Delivery(Instant confirmedAt, String sessionHash, String batchId) {
    }

    @JsonIgnore
    @Field(DispatchFields.DISPATCH)
    private Dispatch dispatch;

    /** 只记录调度元数据，正文和附件复用同一文档的持久化快照。 */
    public record Dispatch(DispatchStatus status, int attempts, Instant nextRetryAt, Instant leaseUntil,
                           String leaseOwner, long leaseVersion, String lastError) {
        public static Dispatch pending(Instant now) {
            // 留给入库回显和即时分发的窗口；进程退出后不依赖内存事件恢复。
            return new Dispatch(DispatchStatus.PENDING, 0, now.plusSeconds(3), null, null, 0, null);
        }
    }
}
