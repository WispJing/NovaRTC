package io.github.xiaotang.novartc.server.util;

import io.github.xiaotang.novartc.server.config.MinioProperties;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 将本应用的 MinIO 对象统一转换为根相对代理路径，访问主机由前端决定。
 */
@Component
@RequiredArgsConstructor
public class MinioUrlResolver {
    private final String objectPath = "/api/file/object/";
    private final MinioProperties minioProperties;

    /**
     * 兼容旧代理地址和 MinIO 直链；非本桶的绝对地址原样返回。
     */
    public String resolve(String value) {
        String objectKey = resolveObjectKey(value);
        if (StringUtils.isBlank(objectKey)) {
            return value;
        }
        return objectPath + minioProperties.getBucket() + "/" + StringUtils.removeStart(objectKey, "/");
    }

    /**
     * 从对象 key 或本应用生成的 MinIO 公共 URL 中还原对象 key。
     */
    public String resolveObjectKey(String value) {
        if (StringUtils.isBlank(value)) {
            return null;
        }
        boolean absolute = isAbsoluteUrl(value) || value.startsWith("//");
        String path = value;
        if (absolute) {
            try {
                path = URI.create(value).getPath();
            } catch (IllegalArgumentException e) {
                return null;
            }
        } else if (!path.startsWith("/")) {
            path = "/" + path;
        }

        // 桶名只在直链或代理路径开头有特殊含义，不能截断 key 或第三方 URL 中的同名目录。
        boolean proxy = path.startsWith(objectPath);
        String normalized = proxy ? path.substring(objectPath.length()) : StringUtils.removeStart(path, "/");
        String bucketPrefix = minioProperties.getBucket() + "/";
        if (normalized.startsWith(bucketPrefix)) {
            return normalized.substring(bucketPrefix.length());
        }
        return absolute || proxy ? null : normalized;
    }

    /**
     * 消息持久化只接受本应用桶内资源，数据库中只保存对象 key。
     */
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

    /**
     * 历史消息中只解析资源字段，兼容旧完整 URL 和新的对象 key。
     */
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

    /**
     * 兼容旧客户端发送的完整地址，回执和分发使用同一份根相对路径。
     */
    public ChatMessage.MsgBody resolveMessageAttachments(ChatMessage.MsgBody message) {
        if (message.hasTextContent()) {
            return message;
        }
        ChatMessage.MsgBody.Builder out = message.toBuilder();
        switch (message.getContentCase()) {
            case IMAGE_CONTENT ->
                    out.getImageContentBuilder().setImageUrl(resolve(message.getImageContent().getImageUrl()));
            case TEXT_AND_IMAGE_CONTENT -> {
                ChatMessage.TextAndImageContent content = message.getTextAndImageContent();
                if (content.hasImageContent()) {
                    out.getTextAndImageContentBuilder().getImageContentBuilder()
                            .setImageUrl(resolve(content.getImageContent().getImageUrl()));
                }
            }
            case FILE_CONTENT -> out.getFileContentBuilder().setFileUrl(resolve(message.getFileContent().getFileUrl()));
            case VIDEO_CONTENT ->
                    out.getVideoContentBuilder().setVideoUrl(resolve(message.getVideoContent().getVideoUrl()));
            case AUDIO_CONTENT ->
                    out.getAudioContentBuilder().setAudioUrl(resolve(message.getAudioContent().getAudioUrl()));
            default -> {
                return message;
            }
        }
        return out.build();
    }

    private boolean isAbsoluteUrl(String value) {
        return StringUtils.startsWithAny(StringUtils.lowerCase(value), "http://", "https://");
    }
}
