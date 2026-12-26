package io.github.xiaotang.novartc.server.hermes.llm;

/**
 * 仅保留错误类别，绝不透传供应商响应、地址、密钥或网络异常 cause。
 */
public final class ProviderException extends RuntimeException {
    public enum Category {
        DISABLED, CONFIGURATION, INVALID_REQUEST, DEADLINE, INTERRUPTED,
        AUTHENTICATION, RATE_LIMIT, CLIENT_ERROR, SERVER_ERROR, NETWORK, INVALID_RESPONSE
    }

    private final Category category;

    public ProviderException(Category category) {
        super("Hermes provider failure: " + category.name());
        this.category = category;
    }

    public Category getCategory() {
        return category;
    }
}
