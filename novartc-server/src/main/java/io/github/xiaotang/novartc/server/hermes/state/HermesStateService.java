package io.github.xiaotang.novartc.server.hermes.state;

import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Hermes 临时状态。Redis 不可用时拒绝新任务/预算/额度，不以内存计数降级。
 * 预算单位是部署者定义的保守调用权重，不是真实价格；预扣后不退款。
 */
@Service
public class HermesStateService {
    private static final long EVENT_TTL_SECONDS = 172800;
    private static final long SEARCH_TTL_SECONDS = 60;
    private static final long EMOTION_TTL_SECONDS = 1800;
    private static final DefaultRedisScript<Long> MARK = script("""
            if redis.call('SET', KEYS[1], '1', 'NX', 'EX', ARGV[1]) then return 1 end
            return 0
            """);
    private static final DefaultRedisScript<Long> ACQUIRE = script("""
            if redis.call('SET', KEYS[1], ARGV[1], 'NX', 'EX', ARGV[2]) then return 1 end
            return 0
            """);
    private static final DefaultRedisScript<Long> OWNS = script("""
            if redis.call('GET', KEYS[1]) == ARGV[1] and redis.call('PTTL', KEYS[1]) > 1000 then
                return 1
            end
            return 0
            """);
    private static final DefaultRedisScript<Long> RELEASE = script("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """);
    private static final DefaultRedisScript<Long> RESERVE = script("""
            local now = tonumber(redis.call('TIME')[1])
            if math.floor(now / 86400) ~= tonumber(ARGV[5]) then return 0 end
            local units = tonumber(ARGV[1])
            local globalLimit = tonumber(ARGV[2])
            local groupLimit = tonumber(ARGV[3])
            local global = tonumber(redis.call('GET', KEYS[1]) or '0')
            local group = tonumber(redis.call('GET', KEYS[2]) or '0')
            if units < 0 or globalLimit <= 0 or groupLimit <= 0 or global < 0 or group < 0 then return 0 end
            if units > globalLimit - global or units > groupLimit - group then return 0 end
            redis.call('INCRBY', KEYS[1], ARGV[1])
            redis.call('INCRBY', KEYS[2], ARGV[1])
            redis.call('EXPIREAT', KEYS[1], ARGV[4])
            redis.call('EXPIREAT', KEYS[2], ARGV[4])
            return 1
            """);
    private static final DefaultRedisScript<Long> QUOTA = script("""
            local now = tonumber(redis.call('TIME')[1])
            if math.floor(now / 3600) ~= tonumber(ARGV[3]) then return 0 end
            local limit = tonumber(ARGV[1])
            local used = tonumber(redis.call('GET', KEYS[1]) or '0')
            if limit <= 0 or used < 0 or used >= limit then return 0 end
            redis.call('INCR', KEYS[1])
            redis.call('EXPIREAT', KEYS[1], ARGV[2])
            return 1
            """);
    private static final DefaultRedisScript<Long> REPLIED = script("""
            if tonumber(ARGV[1]) > 0 then redis.call('SET', KEYS[1], '1', 'EX', ARGV[1]) end
            local turns = tonumber(ARGV[6])
            local previous = redis.call('HGET', KEYS[2], 'speakerId')
            if ARGV[2] == 'false' and previous == ARGV[3] then
                turns = math.max(0, tonumber(redis.call('HGET', KEYS[2], 'turns') or '0') - 1)
            end
            if tonumber(ARGV[7]) > 0 and turns > 0 then
                redis.call('HSET', KEYS[2], 'speakerId', ARGV[3], 'messageId', ARGV[4],
                    'topic', ARGV[5], 'turns', turns)
                redis.call('EXPIRE', KEYS[2], ARGV[7])
            else redis.call('DEL', KEYS[2]) end
            redis.call('SET', KEYS[3], ARGV[8], 'EX', ARGV[9])
            return 1
            """);
    private static final DefaultRedisScript<String> FOLLOWUP = new DefaultRedisScript<>("""
            local values = redis.call('HMGET', KEYS[1], 'speakerId', 'messageId', 'topic', 'turns')
            if not values[1] or not values[4] then return nil end
            return cjson.encode(values)
            """, String.class);

    private final StringRedisTemplate redis;
    private final HermesProperties properties;
    private final Clock clock;
    private final com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();

    @Autowired
    public HermesStateService(StringRedisTemplate redis, HermesProperties properties) {
        this(redis, properties, Clock.systemUTC());
    }

    HermesStateService(StringRedisTemplate redis, HermesProperties properties, Clock clock) {
        this.redis = redis;
        this.properties = properties;
        this.clock = clock;
    }

    public boolean markEvent(String chatId, String messageId) {
        return execute(MARK, List.of(key(chatId, "event:" + digest(messageId))), Long.toString(EVENT_TTL_SECONDS));
    }

    /** 固定租期，不续租。调用者须在每次外部调用及发送前检查 owns 和总 deadline。 */
    public String acquire(String chatId) {
        var runtime = properties.getRuntime();
        if (runtime.getLeaseSeconds() <= runtime.getDeadlineSeconds() || runtime.getDeadlineSeconds() <= 0) {
            return null;
        }
        String owner = UUID.randomUUID().toString();
        return execute(ACQUIRE, List.of(key(chatId, "execution")), owner,
                String.valueOf(runtime.getLeaseSeconds())) ? owner : null;
    }

    public String acquireControl(String chatId) {
        String owner = UUID.randomUUID().toString();
        return execute(ACQUIRE, List.of(key(chatId, "control")), owner,
                String.valueOf(properties.getRuntime().getLeaseSeconds())) ? owner : null;
    }

    public boolean ownsControl(String chatId, String owner) {
        return owner != null && execute(OWNS, List.of(key(chatId, "control")), owner);
    }

    public void releaseControl(String chatId, String owner) {
        if (owner != null) execute(RELEASE, List.of(key(chatId, "control")), owner);
    }

    public boolean owns(String chatId, String owner) {
        return owner != null && execute(OWNS, List.of(key(chatId, "execution")), owner);
    }

    public void release(String chatId, String owner) {
        if (owner != null) execute(RELEASE, List.of(key(chatId, "execution")), owner);
    }

    /** UTC 日双额度原子预扣，任何查询/执行故障均拒绝；零或负预算表示禁止调用。 */
    public boolean reserve(String chatId, int units) {
        return reserve(chatId, (long) units);
    }

    public boolean reserve(String chatId, long units) {
        // Lua number 为 double；超出精确整数范围直接失败关闭，不能近似舍入突破硬上限。
        long maxExact = 9007199254740991L;
        long globalLimit = properties.getBudget().getGlobalDailyUnits();
        long groupLimit = properties.getBudget().getGroupDailyUnits();
        if (units < 0 || units > maxExact || globalLimit > maxExact || groupLimit > maxExact) return false;
        long day = Math.floorDiv(Instant.now(clock).getEpochSecond(), 86400);
        return execute(RESERVE, List.of(prefix() + "budget:global:" + day, key(chatId, "budget:" + day)),
                Long.toString(units), Long.toString(globalLimit), Long.toString(groupLimit),
                Long.toString((day + 1) * 86400), Long.toString(day));
    }

    /** 发送前原子占用小时消息额度（保守不返还），直接/被动分别计数。 */
    public boolean allowReply(String chatId, boolean direct) {
        long hour = Math.floorDiv(Instant.now(clock).getEpochSecond(), 3600);
        int limit = direct ? properties.getBudget().getDirectHourlyLimit() : properties.getBudget().getPassiveHourlyLimit();
        return execute(QUOTA, List.of(key(chatId, "quota:" + direct + ":" + hour)),
                Integer.toString(limit), Long.toString((hour + 1) * 3600), Long.toString(hour));
    }

    public boolean cooling(String chatId) {
        try {
            return Boolean.TRUE.equals(redis.hasKey(key(chatId, "cooldown")));
        } catch (RuntimeException failure) {
            return true;
        }
    }

    public void replied(String chatId, boolean direct, String speakerId, String messageId, String topic, String emotion) {
        // 冷却仅限制被动唤醒；直接提问由调用者跳过 cooling。
        boolean updated = execute(REPLIED, List.of(key(chatId, "cooldown"), key(chatId, "followup"), key(chatId, "emotion")),
                String.valueOf(properties.getRuntime().getCooldownSeconds()), Boolean.toString(direct),
                bounded(speakerId, 256), bounded(messageId, 256), bounded(topic, 512),
                String.valueOf(properties.getRuntime().getFollowupTurns()),
                String.valueOf(properties.getRuntime().getFollowupSeconds()), safeEmotion(emotion), Long.toString(EMOTION_TTL_SECONDS));
        if (!updated) throw new IllegalStateException("Hermes reply state unavailable");
    }

    public Followup followup(String chatId) {
        try {
            String value = redis.execute(FOLLOWUP, List.of(key(chatId, "followup")));
            if (value == null) return null;
            var values = json.readTree(value);
            int turns = values.get(3).asInt();
            return turns > 0 ? new Followup(values.get(0).asText(), values.get(1).asText(), values.get(2).asText(), turns) : null;
        } catch (Exception failure) {
            return null;
        }
    }

    public String emotion(String chatId) {
        try {
            return safeEmotion(redis.opsForValue().get(key(chatId, "emotion")));
        } catch (RuntimeException failure) {
            return "neutral";
        }
    }

    public String cachedSearch(String chatId, String query) {
        try {
            if (properties.getSearch().getCacheSeconds() <= 0) return null;
            return redis.opsForValue().get(searchKey(chatId, query));
        } catch (RuntimeException failure) {
            return null;
        }
    }

    public void cacheSearch(String chatId, String query, String value) {
        int configuredSeconds = properties.getSearch().getCacheSeconds();
        if (value == null || value.length() > 65536 || configuredSeconds <= 0) return;
        try {
            redis.opsForValue().set(searchKey(chatId, query), value,
                    Duration.ofSeconds(Math.min(SEARCH_TTL_SECONDS, configuredSeconds)));
        } catch (RuntimeException ignored) {
            // 缓存是可选优化，不替代预算和锁的失败关闭。
        }
    }

    private boolean execute(DefaultRedisScript<Long> script, List<String> keys, String... args) {
        try {
            return Long.valueOf(1).equals(redis.execute(script, keys, (Object[]) args));
        } catch (RuntimeException failure) {
            return false;
        }
    }

    private String searchKey(String chatId, String query) {
        var search = properties.getSearch();
        String options = search.getEndpoint() + "\n" + search.getSearchDepth() + "\n" + search.getMaxResults()
                + "\n" + search.isIncludeRawContent() + "\n" + search.getMaxContentChars();
        return key(chatId, "search:" + digest(options + "\n" + normalizeQuery(query)));
    }

    private String key(String chatId, String suffix) {
        return prefix() + "group:" + digest(chatId) + ":" + suffix;
    }

    private String prefix() {
        // 共享 hash tag 保证全局/群预算脚本在 Redis Cluster 中同槽。
        return "hermes:{" + digest(properties.getEnvironment() + "\n" + properties.getBotId()) + "}:";
    }

    private static String digest(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Hermes scope must not be empty");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String bounded(String value, int max) {
        return value == null ? "" : value.substring(0, Math.min(max, value.length()));
    }

    private static String normalizeQuery(String query) {
        if (query == null || query.isBlank()) throw new IllegalArgumentException("Search query required");
        return query.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static String safeEmotion(String emotion) {
        return emotion != null && List.of("neutral", "happy", "curious", "concerned", "calm").contains(emotion) ? emotion : "neutral";
    }

    private static DefaultRedisScript<Long> script(String source) {
        return new DefaultRedisScript<>(source, Long.class);
    }

    /** turns 为剩余接续轮数；直接提问重置，关联被动接续消耗一轮。 */
    public record Followup(String speakerId, String messageId, String topic, int turns) { }
}
