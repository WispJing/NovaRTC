package io.github.xiaotang.novartc.server.hermes.wake;

import io.github.xiaotang.novartc.server.hermes.adapter.HermesChatAdapter;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

/** 共享聚合窗口；同群各实例使用同一个 windowId，持续热聊有最大等待边界。 */
@Component
@RequiredArgsConstructor
public class HermesWindowStore {
    private static final DefaultRedisScript<Long> APPEND = new DefaultRedisScript<>("""
            local now = tonumber(ARGV[2])
            if redis.call('EXISTS', KEYS[1]) == 1 and redis.call('HGET', KEYS[1], 'generation') ~= ARGV[8] then
              redis.call('DEL', KEYS[1])
            end
            if redis.call('EXISTS', KEYS[1]) == 0 then
              redis.call('HSET', KEYS[1], 'id', ARGV[1], 'first', now, 'direct', '', 'generation', ARGV[8])
            end
            local first = tonumber(redis.call('HGET', KEYS[1], 'first'))
            local due = math.min(now + tonumber(ARGV[3]), first + tonumber(ARGV[4]))
            local oldDirect = redis.call('HGET', KEYS[1], 'direct')
            if ARGV[5] == '1' then
              redis.call('HSET', KEYS[1], 'direct', ARGV[1])
              due = now
            elseif oldDirect and oldDirect ~= '' then
              due = math.min(due, tonumber(redis.call('HGET', KEYS[1], 'due')) or due)
            end
            local oldSeq = tonumber(redis.call('HGET', KEYS[1], 'seq') or '-1')
            if tonumber(ARGV[7]) >= oldSeq then
              redis.call('HSET', KEYS[1], 'last', ARGV[1], 'seq', ARGV[7])
            end
            redis.call('HSET', KEYS[1], 'due', due)
            redis.call('PEXPIRE', KEYS[1], ARGV[6])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<String> TAKE = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1]) == 0 then return '' end
            local due = tonumber(redis.call('HGET', KEYS[1], 'due'))
            if due > tonumber(ARGV[1]) then return '' end
            local values = redis.call('HMGET', KEYS[1], 'id', 'last', 'direct', 'first', 'generation')
            redis.call('DEL', KEYS[1])
            return cjson.encode(values)
            """, String.class);
    private final StringRedisTemplate redis;
    private final HermesProperties properties;

    public void append(String chatId, String messageId, long chatSeq, boolean direct, String generation) {
        var runtime = properties.getRuntime();
        redis.execute(APPEND, List.of(key(chatId)), messageId, String.valueOf(System.currentTimeMillis()),
                String.valueOf(runtime.getAggregationSeconds() * 1000L), String.valueOf(runtime.getMaxWindowSeconds() * 1000L),
                direct ? "1" : "0", String.valueOf((runtime.getDeadlineSeconds() + runtime.getMaxWindowSeconds()) * 2000L), String.valueOf(chatSeq), generation);
    }

    public boolean pending(String chatId) {
        // Redis 故障抛出，由调度器失败关闭而不是退化为实例内状态。
        return Boolean.TRUE.equals(redis.hasKey(key(chatId)));
    }

    /** 调用前须获得该群执行锁；空字符串表示窗口还未到期。 */
    public String take(String chatId) {
        return redis.execute(TAKE, List.of(key(chatId)), String.valueOf(System.currentTimeMillis()));
    }

    private String key(String chatId) {
        return "im:hermes:window:" + HermesChatAdapter.digest(properties.getEnvironment() + ":" + properties.getBotId() + ":" + chatId);
    }
}
