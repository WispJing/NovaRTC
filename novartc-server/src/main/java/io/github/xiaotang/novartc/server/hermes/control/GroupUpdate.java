package io.github.xiaotang.novartc.server.hermes.control;

/**
 * 只接收群级功能开关，不接受管理员名单、供应商、密钥或预算。null 表示保持原值。
 */
public record GroupUpdate(Boolean enabled, Boolean passiveEnabled, Boolean searchEnabled,
                          Boolean memoryRead, Boolean memoryWrite) {
}
