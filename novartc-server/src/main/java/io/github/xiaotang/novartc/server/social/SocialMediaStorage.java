package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.config.MinioProperties;
import io.minio.GetBucketPolicyArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.ErrorResponseException;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;

/** 不走公共文件代理，不提供对象地址；错误日志中不写对象键和请求签名。 */
@Slf4j
@Component
public class SocialMediaStorage {
    private final MinioClient client;
    private final String bucket;

    SocialMediaStorage(MinioClient client, MinioProperties properties,
                       @Value(BUCKET_CONFIG) String configured) {
        this.client = client;
        this.bucket = configured.isBlank() ? properties.getBucket() + BUCKET_SUFFIX : configured.trim();
        if (bucket.equalsIgnoreCase(properties.getBucket())) {
            throw new IllegalStateException(INVALID_BUCKET);
        }
    }

    /** 上传前检查现有桶策略；权限不足或不是独立私有桶时拒绝写入，不改写运维策略。 */
    void save(String original, String thumb, SocialImageCodec.Image image) {
        try {
            try {
                checkPolicy();
            } catch (ErrorResponseException e) {
                if (!MISSING_BUCKET.equals(e.errorResponse().code())) throw e;
                try {
                    client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
                } catch (ErrorResponseException race) {
                    if (!OWNED_BUCKET.equals(race.errorResponse().code())) throw race;
                }
                checkPolicy();
            }
            put(original, image.original());
            put(thumb, image.thumb());
        } catch (Exception e) {
            throw failure(e);
        }
    }

    private void checkPolicy() throws Exception {
        try {
            String policy = client.getBucketPolicy(GetBucketPolicyArgs.builder().bucket(bucket).build());
            if (policy != null && !policy.isBlank()) throw new IllegalStateException(INVALID_POLICY);
        } catch (ErrorResponseException e) {
            if (!MISSING_POLICY.equals(e.errorResponse().code())) throw e;
        }
    }

    private void put(String key, byte[] data) throws Exception {
        client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                .stream(new ByteArrayInputStream(data), data.length, -1).contentType(MediaType.IMAGE_JPEG_VALUE).build());
    }

    void stream(String key, HttpServletResponse response) throws IOException {
        InputStream stream;
        try {
            stream = client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw failure(e);
        }
        try (stream) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, CACHE_POLICY);
            response.setHeader(CONTENT_OPTIONS, NO_SNIFF);
            response.setContentType(MediaType.IMAGE_JPEG_VALUE);
            stream.transferTo(response.getOutputStream());
        }
    }

    /** 删除已进入回收状态的服务端生成对象，重复执行安全。 */
    public void remove(String key) {
        if (key == null || !key.matches(OBJECT_PATTERN)) {
            throw new IllegalArgumentException(INVALID_KEY);
        }
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (Exception e) {
            throw failure(e);
        }
    }

    private ApplicationException failure(Exception e) {
        log.warn(STORAGE_LOG, e instanceof ErrorResponseException error
                ? error.errorResponse().code() : e.getClass().getSimpleName());
        return new ApplicationException(STORAGE_ERROR);
    }
}
