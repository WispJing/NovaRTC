package io.github.xiaotang.novartc.server.hermes.search;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.hermes.llm.ProviderException;
import io.github.xiaotang.novartc.server.hermes.llm.ProviderHttp;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static io.github.xiaotang.novartc.server.hermes.llm.ProviderException.Category;

/** Tavily POST /search。仅搜索，不抓取 URL；预算、脱敏与隔离缓存由上游负责。 */
@Component
public class TavilySearchClient implements SearchPort {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final HermesProperties properties;
    private final ProviderHttp http;

    @Autowired
    public TavilySearchClient(HermesProperties properties) {
        this(properties, new ProviderHttp());
    }

    public TavilySearchClient(HermesProperties properties, ProviderHttp http) {
        this.properties = properties;
        this.http = http;
    }

    @Override
    public List<SearchResult> search(String query, long deadlineEpochMs) {
        HermesProperties.Search settings = properties.getSearch();
        if (!properties.isEnabled() || settings == null || !settings.isEnabled()) {
            throw new ProviderException(Category.DISABLED);
        }
        if (deadlineEpochMs <= System.currentTimeMillis()) {
            throw new ProviderException(Category.DEADLINE);
        }
        if (query == null || query.isBlank() || query.length() > Math.min(500, settings.getMaxQueryChars())) {
            throw new ProviderException(Category.INVALID_REQUEST);
        }
        if (settings.getApiKey() == null || settings.getApiKey().isBlank()
                || settings.getTimeoutSeconds() <= 0 || settings.getMaxContentChars() <= 0
                || settings.getMaxResults() <= 0 || settings.getSearchDepth() == null
                || !Set.of("basic", "advanced", "fast", "ultra-fast").contains(settings.getSearchDepth())) {
            throw new ProviderException(Category.CONFIGURATION);
        }
        try {
            HermesProperties.validateEndpoint(settings.getEndpoint());
        } catch (IllegalStateException e) {
            throw new ProviderException(Category.CONFIGURATION);
        }
        int maxResults = Math.min(5, settings.getMaxResults());
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("query", query.strip());
        payload.put("search_depth", settings.getSearchDepth());
        payload.put("max_results", maxResults);
        payload.put("topic", "general");
        payload.put("auto_parameters", false);
        payload.put("include_answer", false);
        payload.put("include_images", false);
        payload.put("include_raw_content", settings.isIncludeRawContent());
        JsonNode response = http.post(settings.getEndpoint(), settings.getApiKey(), payload,
                settings.getTimeoutSeconds(), deadlineEpochMs);
        JsonNode results = response.path("results");
        if (!results.isArray()) {
            throw new ProviderException(Category.INVALID_RESPONSE);
        }
        List<SearchResult> output = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode result : results) {
            if (output.size() >= maxResults) {
                break;
            }
            String url = result.path("url").asText("");
            if (!isPublicHttpUrl(url) || !seen.add(url)) {
                continue;
            }
            String content = result.path("content").asText("");
            if (settings.isIncludeRawContent() && result.path("raw_content").isTextual()) {
                content = result.path("raw_content").textValue();
            }
            output.add(new SearchResult("S" + (output.size() + 1),
                    truncate(result.path("title").asText(""), 300), url,
                    truncate(content, settings.getMaxContentChars())));
        }
        return List.copyOf(output);
    }

    /** 不解析域名，避免为结果验证新增网络请求；域名解析后的 SSRF 校验属于未来抓取层。 */
    static boolean isPublicHttpUrl(String url) {
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (url.length() > 2048 || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                    || host == null || uri.getUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535) {
                return false;
            }
            host = host.toLowerCase(Locale.ROOT);
            if (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
            if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
                    || host.endsWith(".internal") || host.contains("%")) {
                return false;
            }
            if (host.startsWith("[")) {
                host = host.substring(1, host.length() - 1);
            }
            if (host.contains(":")) {
                InetAddress address = InetAddress.getByName(host);
                byte[] bytes = address.getAddress();
                return !address.isAnyLocalAddress() && !address.isLoopbackAddress()
                        && !address.isLinkLocalAddress() && !address.isSiteLocalAddress()
                        && !address.isMulticastAddress() && (bytes.length != 16 || (bytes[0] & 0xfe) != 0xfc)
                        && (bytes.length != 4 || isPublicIpv4(bytes));
            }
            if (host.matches("[0-9.]+")) {
                String[] parts = host.split("\\.", -1);
                if (parts.length != 4) {
                    return false;
                }
                byte[] bytes = new byte[4];
                for (int i = 0; i < 4; i++) {
                    if (parts[i].isEmpty() || (parts[i].length() > 1 && parts[i].startsWith("0"))) {
                        return false;
                    }
                    int value = Integer.parseInt(parts[i]);
                    if (value > 255) {
                        return false;
                    }
                    bytes[i] = (byte) value;
                }
                return isPublicIpv4(bytes);
            }
            // 拒绝十六进制和混合数字地址，不将其当公共域名。
            return !host.matches("(?i)(0x[0-9a-f]+|[0-9]+)(\\.(0x[0-9a-f]+|[0-9]+))*")
                    && host.contains(".");
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isPublicIpv4(byte[] bytes) {
        int a = bytes[0] & 255;
        int b = bytes[1] & 255;
        return a != 0 && a != 10 && a != 127 && a < 224
                && !(a == 169 && b == 254) && !(a == 172 && b >= 16 && b <= 31)
                && !(a == 192 && (b == 168 || b == 0)) && !(a == 100 && b >= 64 && b <= 127)
                && !(a == 198 && (b == 18 || b == 19));
    }

    private static String truncate(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        int end = limit;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }
}
