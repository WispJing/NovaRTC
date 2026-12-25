package io.github.xiaotang.novartc.server.netty;

import io.github.xiaotang.novartc.server.config.ChatAccessLog;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.util.AttributeKey;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static io.github.xiaotang.novartc.server.social.constants.SocialValues.REFRESH;

/**
 * 本地连接与群成员缓存，只负责本机内存中的会话读写和消息投递。
 */
@Component
public class LocalSessionDispatcher {
    private final AttributeKey<Map<String, ChannelFuture>> chatWrites =
            AttributeKey.valueOf(LocalSessionDispatcher.class, "chatWrites");
    @Value("${im.dispatch.recent-writes:256}")
    private int recentWrites;
    @Value("${im.dispatch.write-timeout-seconds:5}")
    private int writeTimeoutSeconds;
    private final Map<String, Set<Channel>> userChannels = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> groupMembers = new ConcurrentHashMap<>();
    private final Map<String, Set<Channel>> tokenChannels = new ConcurrentHashMap<>();
    /**
     * 当前已认证连接数，用于连接上限保护与监控指标
     */
    private final AtomicInteger connectionCount = new AtomicInteger(0);

    @PostConstruct
    void validateWriteSettings() {
        if (recentWrites <= 0 || writeTimeoutSeconds <= 0) {
            throw new IllegalArgumentException("im.dispatch.recent-writes 和 write-timeout-seconds 必须为正数");
        }
    }

    public void bindChannel(String userId, String token, Channel channel) {
        channel.attr(NettyAttributes.USER_ID).set(userId);
        channel.attr(NettyAttributes.TOKEN).set(token);
        // 标签页和重连可能共用令牌；旧连接退出时不能摘掉新连接的索引。
        userChannels.compute(userId, (key, channels) -> {
            if (channels == null) channels = ConcurrentHashMap.newKeySet();
            if (channels.add(channel)) connectionCount.incrementAndGet();
            return channels;
        });
        tokenChannels.compute(token, (key, channels) -> {
            if (channels == null) channels = ConcurrentHashMap.newKeySet();
            channels.add(channel);
            return channels;
        });
    }

    /**
     * 获取当前已认证连接数。
     */
    public int getConnectionCount() {
        return connectionCount.get();
    }

    public SessionBinding removeChannel(Channel channel) {
        if (channel == null) {
            return new SessionBinding(null, null, false);
        }
        String userId = channel.attr(NettyAttributes.USER_ID).get();
        String token = channel.attr(NettyAttributes.TOKEN).get();
        if (token != null) {
            tokenChannels.computeIfPresent(token, (key, channels) -> {
                channels.remove(channel);
                return channels.isEmpty() ? null : channels;
            });
        }
        // 异常和 channelInactive 可重复清理，只有实际移除最后一条连接才摘路由。
        AtomicBoolean userOffline = new AtomicBoolean();
        if (userId != null) {
            userChannels.computeIfPresent(userId, (key, channels) -> {
                if (!channels.remove(channel)) return channels;
                connectionCount.decrementAndGet();
                if (!channels.isEmpty()) return channels;
                userOffline.set(true);
                return null;
            });
        }
        return new SessionBinding(userId, token, userOffline.get());
    }

    public Channel getChannelByToken(String token) {
        return tokenChannels.getOrDefault(token, Set.of()).stream().filter(Channel::isActive).findFirst().orElse(null);
    }

    public void closeByToken(String token) {
        tokenChannels.getOrDefault(token, Set.of()).stream().filter(Channel::isActive).forEach(Channel::close);
    }

    public Set<String> getTokensByUserId(String userId) {
        Set<Channel> channels = userChannels.get(userId);
        if (channels == null) {
            return Set.of();
        }
        return channels.stream()
                .map(channel -> channel.attr(NettyAttributes.TOKEN).get())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
    }

    public void sendToUser(String userId, Object msg) {
        Set<Channel> channels = userChannels.get(userId);
        if (channels == null || channels.isEmpty()) {
            return;
        }
        channels.stream()
                .filter(Channel::isActive)
                .filter(channel -> {
                    if (!(msg instanceof ChatMessage.MsgBody body) || !body.hasSocialEvent()) return true;
                    var posts = channel.attr(NettyAttributes.SOCIAL_POSTS).get();
                    if (posts == null) return false;
                    var event = body.getSocialEvent();
                    return !REFRESH.equals(event.getKind()) || event.getPostId().isEmpty() || posts.contains(event.getPostId());
                })
                // 老客户端可能把未知类型当成聊天正文，仅给声明支持的连接发送回执。
                .filter(channel -> !(msg instanceof ChatMessage.MsgBody body)
                        || body.getMessageType() != ChatMessage.MessageType.DELIVERY_ACK
                        || Boolean.TRUE.equals(channel.attr(NettyAttributes.DELIVERY_ACK_SUPPORTED).get()))
                .forEach(channel -> {
                    // 背压保护：写缓冲拥塞说明客户端消费过慢，直接断开防止缓冲无限堆积
                    if (!channel.isWritable()) {
                        ChatAccessLog.log.warn("通道写缓冲拥塞，关闭慢速客户端保护服务端: userId={}, channelId={}",
                                userId, channel.id());
                        channel.close();
                        return;
                    }
                    channel.writeAndFlush(msg);
                });
    }

    /** 仅正文任务和 MQ 消费线程调用。先并行提交全部写入，再共用一个超时预算，不等待客户端 ACK。 */
    public void sendChatBody(Collection<String> users, ChatMessage.MsgBody message) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(writeTimeoutSeconds);
        var writes = new ArrayList<ChannelFuture>();
        for (String user : users) {
            for (Channel channel : userChannels.getOrDefault(user, Set.of())) {
                if (!channel.isActive() || !user.equals(channel.attr(NettyAttributes.USER_ID).get())) continue;
                writes.add(writeOnce(channel, message));
            }
        }
        for (ChannelFuture write : writes) {
            if (!write.isDone() && (write.channel().eventLoop().inEventLoop()
                    || !write.awaitUninterruptibly(deadline - System.nanoTime(), TimeUnit.NANOSECONDS))) {
                throw new IllegalStateException("正文写入未完成: " + message.getMessageId());
            }
            if (!write.isSuccess()) throw new IllegalStateException("正文写入失败: " + message.getMessageId(), write.cause());
        }
    }

    /** 同一连接的并发重试复用在途写入；写失败允许重试，成功仅在有限窗口内去重。 */
    ChannelFuture writeOnce(Channel channel, ChatMessage.MsgBody message) {
        var attribute = channel.attr(chatWrites);
        if (attribute.get() == null) attribute.setIfAbsent(new LinkedHashMap<>());
        Map<String, ChannelFuture> recent = attribute.get();
        synchronized (recent) {
            String id = message.getMessageId();
            ChannelFuture previous = recent.get(id);
            if (previous != null && (!previous.isDone() || previous.isSuccess())) return previous;
            if (!channel.isWritable()) {
                channel.close();
                return channel.newFailedFuture(new IllegalStateException("写缓冲拥塞，已关闭慢速连接"));
            }
            ChannelFuture write = channel.writeAndFlush(message);
            recent.put(id, write);
            if (recent.size() > recentWrites) recent.remove(recent.keySet().iterator().next());
            return write;
        }
    }

    public boolean isLocalChannel(String userId) {
        return !CollectionUtils.isEmpty(userChannels.get(userId));
    }

    public Set<Channel> getLocalChannels(String userId) {
        return userChannels.get(userId);
    }

    public void sendToAllUsers(Object msg) {
        userChannels.values().stream()
                .flatMap(Set::stream)
                .filter(Channel::isActive)
                .forEach(channel -> channel.writeAndFlush(msg));
    }

    /**
     * 获取当前所有有连接的用戶 ID 快照，用于优雅关停时摘除路由。
     */
    public Set<String> getConnectedUserIds() {
        return Set.copyOf(userChannels.keySet());
    }

    /**
     * 向所有在线连接下发系统通知并在写完后关闭，用于优雅迁移。
     */
    public void closeAllWithNotice(String notice) {
        ChatMessage.MsgBody noticeMessage = ChatMessage.MsgBody.newBuilder()
                .setMessageType(ChatMessage.MessageType.SYSTEM)
                .setTimestamp(System.currentTimeMillis())
                .setTextContent(ChatMessage.TextContent.newBuilder().setText(notice).build())
                .build();
        userChannels.values().stream()
                .flatMap(Set::stream)
                .filter(Channel::isActive)
                .forEach(channel -> channel.writeAndFlush(noticeMessage)
                        .addListener(ChannelFutureListener.CLOSE));
    }

    public void sendToUsers(Set<String> userIds, Object msg) {
        if (userIds == null || userIds.isEmpty()) {
            return;
        }
        userIds.forEach(userId -> sendToUser(userId, msg));
    }

    public void addGroupMember(String groupId, String userId) {
        groupMembers.computeIfAbsent(groupId, key -> ConcurrentHashMap.newKeySet()).add(userId);
    }

    public void removeGroupMember(String groupId, String userId) {
        Set<String> members = groupMembers.get(groupId);
        if (members != null) {
            members.remove(userId);
            if (members.isEmpty()) {
                groupMembers.remove(groupId);
            }
        }
    }

    public Set<String> getGroupMembers(String groupId) {
        return groupMembers.getOrDefault(groupId, Set.of());
    }

    public record SessionBinding(String userId, String token, boolean userOffline) {
    }
}
