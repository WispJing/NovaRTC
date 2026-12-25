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
import java.util.Base64;
import java.util.List;
import java.util.function.Function;

/** 游标只记录排序边界，签名绑定用户和查询范围，翻页时重新鉴权。 */
@Component
public class SocialPage {
    private final SecretKeySpec key;

    public SocialPage(@Value("${novartc.social.cursor-secret:}") String secret) {
        byte[] raw = secret.isBlank() ? new SecureRandom().generateSeed(32) : secret.getBytes(StandardCharsets.UTF_8);
        if (raw.length < 32) throw new IllegalArgumentException("朋友圈游标密钥至少 32 字节");
        key = new SecretKeySpec(raw, "HmacSHA256");
    }

    public record Page<T>(List<T> items, String nextCursor, boolean hasMore) {}
    record Boundary(long time, long id) {}

    private byte[] sign(String scope, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal((scope + "\n" + value).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    Boundary parse(String scope, String cursor) {
        if (cursor == null || cursor.isBlank()) return new Boundary(253402300799999L, Long.MAX_VALUE);
        if (cursor.length() < 100) {
            String[] parts = cursor.split("\\.");
            try {
                if (parts.length == 3 && MessageDigest.isEqual(sign(scope, parts[0] + "." + parts[1]), Base64.getUrlDecoder().decode(parts[2]))) {
                    return new Boundary(Long.parseLong(parts[0]), Long.parseLong(parts[1]));
                }
            } catch (IllegalArgumentException ignored) {
                // 对错误格式及错误签名返回相同响应。
            }
        }
        throw new ApplicationException("分页已失效，请刷新");
    }

    <T> Page<T> finish(String scope, List<T> rows, int limit, Function<T, Boundary> position) {
        if (rows.size() <= limit) return new Page<>(rows, null, false);
        Boundary last = position.apply(rows.get(limit - 1));
        String value = last.time + "." + last.id;
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(sign(scope, value));
        return new Page<>(rows.subList(0, limit), value + "." + signature, true);
    }

    static int limit(Integer requested) {
        return requested == null ? 20 : Math.clamp(requested, 1, 50);
    }

    static long id(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0) return id;
        } catch (NumberFormatException ignored) {
            // 非法标识与不可见内容一致。
        }
        throw SocialPolicy.unavailable();
    }
}
