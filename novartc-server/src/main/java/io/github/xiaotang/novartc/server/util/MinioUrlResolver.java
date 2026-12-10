package io.github.xiaotang.novartc.server.util;

import io.github.xiaotang.novartc.server.config.MinioProperties;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 将数据库中的 MinIO 对象 key 转换为当前环境的公共访问地址。
 */
@Component
@RequiredArgsConstructor
public class MinioUrlResolver {
    private final MinioProperties minioProperties;

    /**
     * 解析对象公共访问地址；兼容迁移期间遗留的完整 URL。
     *
     * <p>历史数据里存的是 MinIO 直链（如 {@code http://localhost:9002/novartc/...}），
     * 这类地址在 Docker Desktop + WSL2 下只有宿主机回环可达。开启
     * {@code minio.url-prefix} 指向后端代理前缀后，遗留直链同样会被重写成代理地址，
     * 保证老图片在新部署下也能打开。非本桶的地址（如第三方头像）原样返回。
     */
    public String resolve(String value) {
        if (StringUtils.isBlank(value)) {
            return value;
        }
        String objectKey = resolveObjectKey(value);
        if (StringUtils.isBlank(objectKey)) {
            return value;
        }
        String baseUrl = StringUtils.defaultIfBlank(
                minioProperties.getUrlPrefix(), minioProperties.getEndpoint());
        return StringUtils.removeEnd(baseUrl, "/") + "/"
                + minioProperties.getBucket() + "/" + StringUtils.removeStart(objectKey, "/");
    }

    /**
     * 从对象 key 或本应用生成的 MinIO 公共 URL 中还原对象 key。
     */
    public String resolveObjectKey(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        if (!isAbsoluteUrl(value)) {
            // 兼容三种相对写法：纯对象 key、带桶名前缀、以及已经过代理前缀的地址
            // （如 /api/file/object/novartc/image/... ）。最后一种必须能还原成
            // 对象 key，否则 resolve 反复作用于同一地址会不断叠加前缀。
            String normalized = StringUtils.removeStart(value, "/");
            String bucketPrefix = minioProperties.getBucket() + "/";
            String bucketSegment = "/" + bucketPrefix;
            int bucketIndex = StringUtils.indexOf(normalized, bucketSegment);
            if (bucketIndex >= 0) {
                return StringUtils.substring(normalized, bucketIndex + bucketSegment.length());
            }
            return StringUtils.removeStart(normalized, bucketPrefix);
        }
        try {
            String path = URI.create(value).getPath();
            String bucketPath = "/" + minioProperties.getBucket() + "/";
            int bucketIndex = StringUtils.indexOf(path, bucketPath);
            if (bucketIndex < 0) {
                return null;
            }
            return StringUtils.substring(path, bucketIndex + bucketPath.length());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** 消息持久化只接受本应用桶内资源，数据库中只保存对象 key。 */
    public String messageObjectKey(String value) {
        if (StringUtils.isBlank(value)) {
            return value;
        }
        if (value.startsWith("//") || (!isAbsoluteUrl(value) && value.contains(":"))) {
            throw new IllegalArgumentException("消息资源地址格式无效");
        }
        String key = resolveObjectKey(value);
        if (!isAbsoluteUrl(value)) {
            key = StringUtils.removeStart(key, minioProperties.getBucket() + "/");
        }
        if (StringUtils.isBlank(key)) {
            throw new IllegalArgumentException("消息资源必须是本应用存储桶中的对象");
        }
        return minioProperties.getBucket() + "/" + key;
    }

    /** 历史消息中只解析资源字段，兼容旧完整 URL 和新的对象 key。 */
    public Object resolveMessageContent(Object content) {
        if (!(content instanceof Map<?, ?> source)) {
            return content;
        }
        Map<Object, Object> resolved = new LinkedHashMap<>(source);
        for (String field : List.of("imageUrl", "fileUrl", "videoUrl", "audioUrl")) {
            if (resolved.get(field) instanceof String value) {
                resolved.put(field, resolve(value));
            }
        }
        return resolved;
    }

    private boolean isAbsoluteUrl(String value) {
        return StringUtils.startsWithAny(StringUtils.lowerCase(value), "http://", "https://");
    }
}
