package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.config.UserContextHolder;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.time.Duration;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;

/**
 * 登录拦截器之后运行，按账号、来源和交互对象限流；Redis 不可用时不放行写入。
 */
@Component
@RequiredArgsConstructor
public class SocialGuard implements HandlerInterceptor {
    private final SocialPolicy policy;
    private final StringRedisTemplate redis;
    @Value(WRITE_LIMIT)
    private int writes;
    @Value(UPLOAD_LIMIT)
    private int uploads;
    @Value(REPORT_LIMIT)
    private int reports;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 跨域预检不携带登录凭据，实际业务请求仍需经过权限和限流检查。
        if (CorsUtils.isPreFlightRequest(request)) return true;
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        String viewer = UserContextHolder.getUserId();
        policy.requireAccess(viewer);
        String route = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        boolean upload = route.endsWith(UPLOAD_SUFFIX);
        if (!upload && !route.endsWith(CREATE_SUFFIX) && !route.endsWith(SET_SUFFIX) && !route.endsWith(APPEAL_SUFFIX))
            return true;
        int limit = upload ? uploads : route.contains(REPORT_PATH) ? reports : writes;
        check(route + USER_KEY + viewer, limit);
        check(route + IP_KEY + request.getRemoteAddr(), limit * 20);
        return true;
    }

    void interaction(String viewer, String postId) {
        check(INTERACTION_KEY + viewer + KEY_SEPARATOR + postId, Math.max(1, writes / 2));
    }

    private void check(String key, int max) {
        long now = System.currentTimeMillis() / 1000;
        String bucket = LIMIT_PREFIX + key + KEY_SEPARATOR + now / 60;
        Long count = redis.opsForValue().increment(bucket);
        if (Long.valueOf(1).equals(count)) redis.expire(bucket, Duration.ofMinutes(2));
        if (count == null || count > max) {
            throw new ApplicationException(RATE_LIMITED, Map.of(RETRY_AFTER, 60 - now % 60));
        }
    }
}
