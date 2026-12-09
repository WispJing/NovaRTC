package io.github.xiaotang.novartc.server.queue.local;

import io.github.xiaotang.novartc.server.netty.LocalSessionDispatcher;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.queue.common.ChatDeliveryGuard;
import io.github.xiaotang.novartc.server.service.UserRelationCacheService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.Set;

/**
 * Created on 2026/3/10 13:46
 *
 * @author tangj
 * @description
 */
@Service
@ConditionalOnProperty(prefix = "rocketmq", name = "enabled", havingValue = "false", matchIfMissing = true)
@RequiredArgsConstructor
public class LocalChatDispatchService implements ChatDispatchService {
    private static final Logger log = LoggerFactory.getLogger(LocalChatDispatchService.class);
    private final LocalSessionDispatcher localSessionDispatcher;
    private final ChatDeliveryGuard chatDeliveryGuard;
    private final io.github.xiaotang.novartc.server.service.GroupManagementService groups;

    @Override
    public void dispatch(ChatMessage.MsgBody message) {
        // 根据消息类型解析接收者
        if (message.getIsGroup()) {
            String groupId = message.getGroupChatInfo().getGroupId();
            Set<String> members = groups.activeMembers(groupId, message.getGroupChatInfo().getChatId());
            if (members.isEmpty()) {
                log.warn("群消息无接收成员 groupId={} messageId={}", groupId, message.getMessageId());
            }
            for (String userId : members) {
                if (chatDeliveryGuard.mayDeliver(message)) {
                    localSessionDispatcher.sendToUser(userId, message);
                }
            }
        } else {
            String targetUserId = message.getSingleChatInfo().getUser2Id();
            if (chatDeliveryGuard.mayDeliver(message)) {
                localSessionDispatcher.sendToUser(targetUserId, message);
            }
        }
    }
}
