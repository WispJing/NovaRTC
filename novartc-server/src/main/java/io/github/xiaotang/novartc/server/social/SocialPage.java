package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;

import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/**
 * 游标只记录排序边界，签名绑定用户和查询范围，翻页时重新鉴权。
 */
@Component
public class SocialPage {
    private final SecretKeySpec key;

    public SocialPage(@Value(CURSOR_SECRET) String secret) {
        byte[] raw = secret.isBlank() ? new SecureRandom().generateSeed(32) : secret.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32) throw new IllegalArgumentException(SECRET_TOO_SHORT);
        key = new SecretKeySpec(raw, MAC_ALGORITHM);
    }

    public record Page<T>(List<T> items, String nextCursor, boolean hasMore) {
    }

    public record Boundary(long time, String id) {
        public LocalDateTime timestamp() {
            return LocalDateTime.ofInstant(Instant.ofEpochMilli(time), ZoneOffset.UTC);
        }
    }

    private byte[] sign(String scope, String value) {
        try {
            Mac mac = Mac.getInstance(MAC_ALGORITHM);
            mac.init(key);
            return mac.doFinal((scope + SIGN_SEPARATOR + value).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    Boundary parse(String scope, String cursor) {
        if (cursor == null || cursor.isBlank()) return new Boundary(253402300799999L, CURSOR_MAX_ID);
        if (cursor.length() < 100) {
            String[] parts = cursor.split(CURSOR_SPLIT, -1);
            try {
                if (parts.length == 3 && MessageDigest.isEqual(sign(scope, parts[0] + CURSOR_SEPARATOR + parts[1]), Base64.getUrlDecoder().decode(parts[2]))) {
                    // 旧版仅按自增 ID 分页的游标时间为 0，不能用作复合排序边界。
                    long time = Long.parseLong(parts[0]);
                    if (time > 0 && SOCIAL_ID_PATTERN.matcher(parts[1]).matches()) return new Boundary(time, parts[1]);
                }
            } catch (IllegalArgumentException ignored) {
                // 对错误格式及错误签名返回相同响应。
            }
        }
        throw new ApplicationException(INVALID_CURSOR);
    }

    <T> Page<T> finish(String scope, List<T> rows, int limit, Function<T, Boundary> position) {
        if (rows.size() <= limit) return new Page<>(rows, null, false);
        Boundary last = position.apply(rows.get(limit - 1));
        String value = last.time + CURSOR_SEPARATOR + last.id;
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(sign(scope, value));
        return new Page<>(rows.subList(0, limit), value + CURSOR_SEPARATOR + signature, true);
    }

    static int limit(Integer requested) {
        return requested == null ? 20 : Math.clamp(requested, 1, 50);
    }

    public static String id(String value) {
        if (value != null && SOCIAL_ID_PATTERN.matcher(value).matches()) return value;
        throw SocialPolicy.unavailable();
    }
}
