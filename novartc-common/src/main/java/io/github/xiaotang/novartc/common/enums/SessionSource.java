package io.github.xiaotang.novartc.common.enums;

import java.time.Duration;

/** 登录来源决定会话的 Redis 命名空间和滑动有效期。 */
public enum SessionSource {
    IM(LoginScope.IM, "login:", Duration.ofMinutes(300)),
    ADMIN(LoginScope.ADMIN, "admin:", Duration.ofMinutes(300));

    private final LoginScope scope;
    private final String namespace;
    private final Duration ttl;

    SessionSource(LoginScope scope, String namespace, Duration ttl) {
        this.scope = scope;
        this.namespace = namespace;
        this.ttl = ttl;
    }

    public LoginScope scope() {
        return scope;
    }

    public String tokenKey(String token) {
        return namespace + "token:" + token;
    }

    public String userTokensKey(String userId) {
        return namespace + "user:" + userId;
    }

    public Duration ttl() {
        return ttl;
    }
}
