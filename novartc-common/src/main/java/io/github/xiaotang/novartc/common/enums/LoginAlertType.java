package io.github.xiaotang.novartc.common.enums;

/** 登录风险事件及对应告警级别。 */
public enum LoginAlertType {
    LOGIN_BANNED("HIGH"),
    PASSWORD_ERROR("MEDIUM"),
    MULTI_CLIENT("LOW");

    private final String level;

    LoginAlertType(String level) {
        this.level = level;
    }

    public String level() {
        return level;
    }
}
