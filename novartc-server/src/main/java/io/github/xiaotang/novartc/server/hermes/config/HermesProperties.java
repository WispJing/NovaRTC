package io.github.xiaotang.novartc.server.hermes.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.ToString;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;

/** Hermes 配置；关闭功能时不要求供应商密钥。endpoint 为完整请求地址。 */
@Data
@Component
@ConfigurationProperties("im.hermes")
public class HermesProperties {
    private boolean enabled = false;
    private String environment = "dev";
    private String botId = "hermes";
    private String name = "Hermes";
    private String avatarUrl = "";
    private List<String> aliases = new ArrayList<>(List.of("Hermes"));
    private Set<String> automatedUserIds = new LinkedHashSet<>();
    private String persona = "你是 Hermes，一个群聊 AI 助手。友善、克制、简洁，不伪装真人，不编造事实。";
    private List<String> blockedTerms = new ArrayList<>();
    private GroupPolicy defaultGroup = new GroupPolicy();
    /** 仅用于拒绝未迁移的旧配置，绝不参与授权。 */
    private Map<String, GroupPolicy> groups = new LinkedHashMap<>();
    private Models models = new Models();
    private Search search = new Search();
    private Memory memory = new Memory();
    private Runtime runtime = new Runtime();
    private Budget budget = new Budget();

    public enum WakeMode { MENTION, PASSIVE, HYBRID }

    @Data
    public static class GroupPolicy {
        private boolean enabled = true;
        private boolean passiveEnabled = false;
        private WakeMode wakeMode = WakeMode.HYBRID;
        private List<String> keywords = new ArrayList<>();
        private double passiveProbability = 0.5;
        private boolean searchEnabled = true;
        private boolean memoryRead = false;
        private boolean memoryWrite = false;
        private Set<String> managerIds = new LinkedHashSet<>();
        private String timeZone = "Asia/Shanghai";
        private LocalTime quietStart;
        private LocalTime quietEnd;
    }

    @Data
    public static class Models {
        private ModelProfile router = new ModelProfile();
        private ModelProfile reply = new ModelProfile();
        private ModelProfile escalate = new ModelProfile();
        private double escalationThreshold = 0.7;

        public Models() {
            router.setMaxTokens(256);
            router.setTimeoutSeconds(10);
            router.setJsonMode(true);
        }
    }

    @Data
    public static class ModelProfile {
        private String endpoint;
        @ToString.Exclude
        private String apiKey;
        private String model;
        private int maxTokens = 1024;
        private Double temperature;
        private int timeoutSeconds = 30;
        private boolean jsonMode = false;
    }

    @Data
    public static class Search {
        private boolean enabled = false;
        private String endpoint = "https://api.tavily.com/search";
        @ToString.Exclude
        private String apiKey;
        private int timeoutSeconds = 10;
        private int maxResults = 5;
        private int maxQueryChars = 500;
        private int maxContentChars = 2000;
        private String searchDepth = "basic";
        private boolean includeRawContent = false;
        private int cacheSeconds = 300;
    }

    @Data
    public static class Memory {
        private boolean enabled = false;
        private String baseUrl = "http://127.0.0.1:8011";
        @ToString.Exclude
        private String apiKey;
        private int timeoutSeconds = 10;
        private int topK = 5;
        private int maxChars = 3000;
    }

    @Data
    public static class Runtime {
        private int aggregationSeconds = 3;
        private int maxWindowSeconds = 10;
        private int deadlineSeconds = 45;
        private int leaseSeconds = 90;
        private int contextMessages = 20;
        private int contextChars = 12000;
        private int maxReplyChars = 3000;
        private int cooldownSeconds = 30;
        private int followupSeconds = 90;
        private int followupTurns = 3;
        private int queueCapacity = 64;
        private int corePoolSize = 2;
        private int maxPoolSize = 4;
        private int memoryPoolSize = 1;
        private int memoryQueueCapacity = 32;
    }

    @Data
    public static class Budget {
        private long globalDailyUnits = 100000;
        private long groupDailyUnits = 10000;
        private long routerUnits = 1;
        private long replyUnits = 10;
        private long escalateUnits = 30;
        private long searchUnits = 5;
        private long memoryUnits = 5;
        private int passiveHourlyLimit = 10;
        private int directHourlyLimit = 60;
    }

    /** 仅在全局启用时校验依赖；错误只描述配置项，不输出配置值。 */
    @PostConstruct
    public void validate() {
        require(groups == null || groups.isEmpty(), "groups removed; migrate to default-group");
        if (!enabled) {
            return;
        }
        require(text(environment) && text(botId) && text(name), "identity");
        require(environment.matches("[a-zA-Z0-9_-]{1,64}") && botId.matches("[a-zA-Z0-9_:-]{1,64}"), "scope");
        require(models != null && runtime != null && budget != null && search != null && memory != null,
                "sections");
        validateProfile(models.getRouter());
        validateProfile(models.getReply());
        validateProfile(models.getEscalate());
        require(Double.isFinite(models.escalationThreshold) && models.escalationThreshold >= 0
                && models.escalationThreshold <= 1, "models.escalationThreshold");
        require(bounded(runtime.aggregationSeconds, 60) && bounded(runtime.maxWindowSeconds, 120)
                && runtime.maxWindowSeconds >= runtime.aggregationSeconds, "runtime.aggregation");
        require(bounded(runtime.deadlineSeconds, 300) && bounded(runtime.leaseSeconds, 600)
                && runtime.deadlineSeconds > runtime.maxWindowSeconds
                && runtime.leaseSeconds >= runtime.deadlineSeconds + 10, "runtime.deadline/lease");
        require(bounded(runtime.contextMessages, 200) && bounded(runtime.contextChars, 200000)
                && bounded(runtime.maxReplyChars, 12000) && bounded(runtime.cooldownSeconds, 3600)
                && bounded(runtime.followupSeconds, 3600) && bounded(runtime.followupTurns, 20), "runtime.limits");
        require(bounded(runtime.queueCapacity, 4096) && bounded(runtime.corePoolSize, 64)
                && bounded(runtime.maxPoolSize, 128) && runtime.maxPoolSize >= runtime.corePoolSize
                && bounded(runtime.memoryPoolSize, 16) && bounded(runtime.memoryQueueCapacity, 4096),
                "runtime.executor");
        require(bounded(budget.globalDailyUnits, 1_000_000_000_000L)
                && bounded(budget.groupDailyUnits, 1_000_000_000_000L)
                && bounded(budget.routerUnits, 1_000_000) && bounded(budget.replyUnits, 1_000_000)
                && bounded(budget.escalateUnits, 1_000_000) && bounded(budget.searchUnits, 1_000_000)
                && bounded(budget.memoryUnits, 1_000_000) && bounded(budget.passiveHourlyLimit, 1000)
                && bounded(budget.directHourlyLimit, 10000), "budget");
        if (search.enabled) {
            validateEndpoint(search.endpoint);
            require(text(search.apiKey) && bounded(search.timeoutSeconds, 60) && bounded(search.maxResults, 5)
                    && bounded(search.maxQueryChars, 500) && bounded(search.maxContentChars, 12000)
                    && bounded(search.cacheSeconds, 86400) && search.searchDepth != null
                    && Set.of("basic", "advanced", "fast", "ultra-fast").contains(search.searchDepth), "search");
        }
        if (memory.enabled) {
            validateEndpoint(memory.baseUrl);
            require(text(memory.apiKey) && bounded(memory.timeoutSeconds, 60) && bounded(memory.topK, 50)
                    && bounded(memory.maxChars, 100000), "memory");
        }
        GroupPolicy policy = defaultGroup;
        require(policy != null && policy.wakeMode != null, "defaultGroup");
        try {
            ZoneId.of(policy.timeZone);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid Hermes configuration: defaultGroup.timeZone");
        }
        require(Double.isFinite(policy.passiveProbability) && policy.passiveProbability >= 0
                && policy.passiveProbability <= 1, "defaultGroup.passiveProbability");
        require((policy.quietStart == null) == (policy.quietEnd == null), "defaultGroup.quietHours");
        require(!(policy.memoryRead || policy.memoryWrite) || memory.enabled, "defaultGroup.memory");
    }

    public static void validateProfile(ModelProfile profile) {
        require(profile != null, "model.profile");
        validateEndpoint(profile.endpoint);
        require(text(profile.apiKey) && text(profile.model) && bounded(profile.maxTokens, 131072)
                && bounded(profile.timeoutSeconds, 120), "model.credentials/limits");
        require(profile.temperature == null || (Double.isFinite(profile.temperature)
                && profile.temperature >= 0 && profile.temperature <= 2), "model.temperature");
    }

    public static void validateEndpoint(String endpoint) {
        try {
            URI uri = URI.create(endpoint);
            require(("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null && uri.getFragment() == null
                    && uri.getRawQuery() == null, "endpoint");
        } catch (RuntimeException e) {
            throw new IllegalStateException("Invalid Hermes configuration: endpoint");
        }
    }

    private static boolean bounded(long value, long maximum) {
        return value > 0 && value <= maximum;
    }

    private static boolean text(String value) {
        return value != null && !value.isBlank();
    }

    private static void require(boolean valid, String field) {
        if (!valid) {
            throw new IllegalStateException("Invalid Hermes configuration: " + field);
        }
    }
}
