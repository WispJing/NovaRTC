package io.github.xiaotang.novartc.common.enums;

/** Redis 会话 Hash 字段名。 */
public enum SessionField {
    USER_ID("userId"),
    CLIENT_TYPE("clientType"),
    LOGIN_TIME("loginTime");

    private final String key;

    SessionField(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }
}
