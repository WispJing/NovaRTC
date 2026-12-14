package io.github.xiaotang.novartc.common.util;


import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Map;

/**
 * Created on 2026/3/18 14:53
 *
 * @author tangj
 * @description
 */
public class JwtUtil {
    private final SecretKey key;
    private final long expirationMillis;

    public JwtUtil(String secret, Duration expiration) {
        // 未配置时沿用旧签名密钥，保证已签发的令牌仍可验证。
        String signingSecret = secret == null ? "NovaRTC-Secret-Key-xiaotang-123456" : secret;
        this.key = Keys.hmacShaKeyFor(signingSecret.getBytes(StandardCharsets.UTF_8));
        this.expirationMillis = expiration.toMillis();
        if (expirationMillis <= 0) {
            throw new IllegalArgumentException("JWT 有效期必须为正数");
        }
    }

    /**
     * 生成 Token
     */
    public String generateToken(String userId, Map<String, Object> claims) {
        long now = System.currentTimeMillis();

        return Jwts.builder()
                .subject(userId)
                .issuedAt(new Date(now))
                .expiration(new Date(now + expirationMillis))
                .claims(claims)
                .signWith(key)
                .compact();
    }

    /**
     * 解析 Token
     */
    public Claims parseToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * 获取 userId
     */
    public String getUserId(String token) {
        return parseToken(token).getSubject();
    }

    /**
     * 是否过期
     */
    public boolean isExpired(String token) {
        return parseToken(token)
                .getExpiration()
                .before(new Date());
    }

    /**
     * 校验 Token
     */
    public boolean validate(String token) {
        try {
            parseToken(token);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 刷新 Token
     */
    public String refreshToken(String token) {
        Claims claims = parseToken(token);
        return generateToken(claims.getSubject(), claims);
    }
}
