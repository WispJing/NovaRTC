package io.github.xiaotang.novartc.server.queue;

import io.github.xiaotang.novartc.server.proto.ChatMessage;

public interface ChatDispatchService {
    /**
     * 正文交接失败抛出异常供任务重试；返回不代表客户端已收到或已读。
     */
    void dispatch(ChatMessage.MsgBody message);
}
