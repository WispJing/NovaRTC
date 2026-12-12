package io.github.xiaotang.novartc.server.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * MinIO 对象存储配置。
 */
@Data
@Component
@ConfigurationProperties(prefix = "minio")
public class MinioProperties {
    /**
     * MinIO API 地址，如 http://localhost:9000
     */
    private String endpoint;
    /**
     * 访问密钥 ID
     */
    private String accessKey;
    /**
     * 访问密钥
     */
    private String secretKey;
    /**
     * 默认存储桶名称
     */
    private String bucket = "novartc";
    /**
     * @deprecated 仅兼容旧配置，文件访问地址由客户端决定，不再使用此前缀。
     */
    @Deprecated
    private String urlPrefix;
    /**
     * 单文件大小上限（MB）
     */
    private Long maxFileSize = 20L;
    /**
     * 允许上传的扩展名白名单
     */
    private List<String> allowedExtensions;
}
