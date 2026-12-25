package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.config.UserContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Duration;
import java.util.Map;

/** 登录拦截器之后运行，按账号、来源和交互对象限流；Redis 不可用时不放行写入。 */
@Component
@RequiredArgsConstructor
public class SocialGuard implements HandlerInterceptor {
    private final SocialPolicy policy;
    private final StringRedisTemplate redis;
    @Value("${novartc.social.writes-per-minute:60}") private int writes;
    @Value("${novartc.social.uploads-per-minute:30}") private int uploads;
    @Value("${novartc.social.reports-per-minute:5}") private int reports;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        response.setHeader("Cache-Control", "private, no-store");
        String viewer = UserContextHolder.getUserId();
        policy.requireAccess(viewer);
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        if (!route.endsWith("/create") && !route.endsWith("/upload") && !route.endsWith("/set") && !route.endsWith("/appeal")) return true;
        int limit = route.endsWith("/upload") ? uploads : route.contains("/report/") ? reports : writes;
        check(route + ":user:" + viewer, limit);
        check(route + ":ip:" + request.getRemoteAddr(), limit * 20);
        return true;
    }

    void interaction(String viewer, long postId) {
        check("interaction:" + viewer + ":" + postId, Math.max(1, writes / 2));
    }

    private void check(String key, int max) {
        long now = System.currentTimeMillis() / 1000;
        String bucket = "social:limit:" + key + ":" + now / 60;
        Long count = redis.opsForValue().increment(bucket);
        if (Long.valueOf(1).equals(count)) redis.expire(bucket, Duration.ofMinutes(2));
        if (count == null || count > max) {
            throw new ApplicationException("操作过于频繁，请稍后再试", Map.of("retryAfter", 60 - now % 60));
        }
    }
}
