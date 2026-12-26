package io.github.xiaotang.novartc.server.entity.mongodb;

/**
 * 消息文档映射与查询共用的字段路径；分发任务内部字段见 {@link DispatchFields}。
 */
public final class MessageFields {
    private MessageFields() {
    }

    public static final String COLLECTION = "message";
    public static final String MESSAGE_ID_INDEX = "idx_message_id";
    public static final String CHAT_SEQ_INDEX = "idx_chat_seq";

    public static final String DOCUMENT_ID = "_id";
    public static final String MESSAGE_ID = "message_id";
    public static final String CLIENT_MESSAGE_ID = "client_message_id";
    public static final String CHAT_ID = "chat_id";
    public static final String CHAT_TYPE = "chat_type";
    public static final String CHAT_SEQ = "chat_seq";
    public static final String SENDER_ID = "sender_id";
    public static final String SENDER_NAME = "sender_name";
    public static final String SENDER_AVATAR_URL = "sender_avatar_url";
    public static final String TARGET_USER_ID = "target_user_id";
    public static final String IS_GROUP = "is_group";
    public static final String GROUP_ID = "group_id";
    public static final String MENTION_USER_IDS = "mention_user_ids";
    public static final String MENTION_ALL = "mention_all";
    public static final String MESSAGE_TYPE = "message_type";
    public static final String MESSAGE_TEXT = "message_text";
    public static final String CONTENT_JSON = "content_json";
    public static final String SERVER_TIME = "server_time";
    public static final String CLIENT_TIME = "client_time";
    public static final String REQUEST_FINGERPRINT = "request_fingerprint";
    public static final String REPLY_MESSAGE_ID = "reply_message_id";
    public static final String FORWARD_MESSAGE_ID = "forward_message_id";
    public static final String RECALLED = "recalled";

    /**
     * 单聊首次送达确认及其批次标识，区别于分发任务。
     */
    public static final String DELIVERY = "delivery";
    public static final String DELIVERY_BATCH_ID = DELIVERY + ".batchId";
    public static final String DELIVERY_DEVICES = "delivery_devices";
}
