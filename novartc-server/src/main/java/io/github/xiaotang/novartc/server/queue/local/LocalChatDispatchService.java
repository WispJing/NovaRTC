package io.github.xiaotang.novartc.server.queue.local;

import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.queue.common.ChatDeliveryGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(prefix = "rocketmq", name = "enabled", havingValue = "false", matchIfMissing = true)
@RequiredArgsConstructor
public class LocalChatDispatchService implements ChatDispatchService {
    private final ChatDeliveryGuard chatDeliveryGuard;

    @Override
    public void dispatch(ChatMessage.MsgBody message) {
        chatDeliveryGuard.deliverLocal(message);
    }
}
