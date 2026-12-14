package io.github.xiaotang.novartc.common.enums;

/** 登录管控范围，ALL 同时覆盖 IM 和后台。 */
public enum LoginScope {
    IM, ADMIN, ALL;

    public boolean matches(String controlScope) {
        return name().equals(controlScope) || ALL.name().equals(controlScope);
    }
}
