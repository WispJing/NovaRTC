package io.github.xiaotang.novartc.server.controller;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.config.MinioProperties;
import io.github.xiaotang.novartc.server.util.MinioUtil;
import io.minio.StatObjectResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.util.StreamUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 对象读取代理控制器：把 MinIO 中的对象经后端自身端口转发出去。
 *
 * <p>背景：Docker Desktop + WSL2 环境下 MinIO 发布的宿主机端口（如 9002）只在
 * 127.0.0.1 可达，内网 IP 访问会被丢弃。图片/视频由浏览器直接加载 MinIO 直链，
 * 因此内网其他机器无法取图。这里改由后端 7000 端口代理，前端无需直连 MinIO。
 *
 * <p>路径形如 {@code /api/file/object/{bucket}/{objectKey}}，与
 * {@code minio.url-prefix} 配置拼接出的地址一致。桶本身已开启公共读
 * （见 MinioFileStorageServiceImpl#initBucket），故该接口同样免登录。
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/file")
public class FileObjectController {
    private static final Logger logger = LoggerFactory.getLogger(FileObjectController.class);

    /** 代理路径中切分桶名与对象 key 的分隔符 */
    private static final String OBJECT_PATH = "/object/";

    private final MinioProperties minioProperties;
    private final MinioUtil minioUtil;

    /**
     * 读取对象并按需支持 Range 分片，供 img/video/audio 标签直接使用。
     */
    @GetMapping("/object/**")
    public void read(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String bucketAndKey = resolvePath(request);
        if (StringUtils.isBlank(bucketAndKey)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        int separator = bucketAndKey.indexOf('/');
        if (separator <= 0 || separator == bucketAndKey.length() - 1) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        String bucket = bucketAndKey.substring(0, separator);
        String objectKey = bucketAndKey.substring(separator + 1);
        // 只允许代理本应用配置的桶，避免借接口读取其他桶
        if (!StringUtils.equals(bucket, minioProperties.getBucket())) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        // 拒绝路径穿越写法，防止拼出桶外或跨目录的对象名
        if (objectKey.contains("../") || objectKey.startsWith("..") || objectKey.contains("/..")) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        StatObjectResponse stat;
        try {
            stat = minioUtil.statObject(bucket, objectKey);
        } catch (ApplicationException e) {
            // 对象不存在时按 404 返回，避免前端每张失效图片都变成 500 噪音
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        long totalSize = stat.size();
        String contentType = StringUtils.defaultIfBlank(
                stat.contentType(), "application/octet-stream");

        long start = 0;
        long end = totalSize - 1;
        boolean partial = false;
        String rangeHeader = request.getHeader(HttpHeaders.RANGE);
        if (StringUtils.startsWith(rangeHeader, "bytes=")) {
            long[] range = parseRange(rangeHeader.substring("bytes=".length()), totalSize);
            if (range == null) {
                response.setHeader(HttpHeaders.CONTENT_RANGE, "bytes */" + totalSize);
                response.sendError(HttpServletResponse.SC_REQUESTED_RANGE_NOT_SATISFIABLE);
                return;
            }
            start = range[0];
            end = range[1];
            partial = true;
        }

        long length = totalSize == 0 ? 0 : end - start + 1;
        response.setContentType(contentType);
        response.setHeader(HttpHeaders.ACCEPT_RANGES, "bytes");
        // 与后端同源输出用户上传内容，禁止浏览器按内容嗅探成脚本
        response.setHeader("X-Content-Type-Options", "nosniff");
        // 对象名含随机 UUID，内容不会变化，可直接长缓存
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
        if (partial) {
            response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
            response.setHeader(HttpHeaders.CONTENT_RANGE,
                    "bytes " + start + "-" + end + "/" + totalSize);
        }
        response.setContentLengthLong(length);
        if (length == 0) {
            return;
        }

        try (InputStream inputStream = minioUtil.getObject(bucket, objectKey, start, length)) {
            StreamUtils.copy(inputStream, response.getOutputStream());
        } catch (IOException e) {
            // 客户端中断（如视频拖拽、切换会话）属正常现象，不记为错误
            logger.debug("对象代理输出中断: {}/{}, 原因: {}", bucket, objectKey, e.getMessage());
        }
    }

    /**
     * 从请求路径中提取 {@code bucket/objectKey}，并做 URL 解码。
     */
    private String resolvePath(HttpServletRequest request) {
        String uri = StringUtils.defaultString(request.getRequestURI());
        String contextPath = StringUtils.defaultString(request.getContextPath());
        if (StringUtils.isNotEmpty(contextPath) && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        int index = uri.indexOf(OBJECT_PATH);
        if (index < 0) {
            return null;
        }
        String raw = uri.substring(index + OBJECT_PATH.length());
        if (StringUtils.isBlank(raw)) {
            return null;
        }
        // 对象 key 按路径语义解码，路径中的 + 不应被当成空格
        return UriUtils.decode(raw, StandardCharsets.UTF_8);
    }

    /**
     * 解析单区间 Range 请求头，返回 {@code [start, endInclusive]}，无法满足时返回 {@code null}。
     */
    private long[] parseRange(String rangeValue, long totalSize) {
        String value = StringUtils.trimToEmpty(rangeValue);
        int dashIndex = value.indexOf('-');
        if (dashIndex < 0) {
            return null;
        }
        String startText = StringUtils.trimToEmpty(value.substring(0, dashIndex));
        String endText = StringUtils.trimToEmpty(value.substring(dashIndex + 1));
        long start;
        long end;
        try {
            if (StringUtils.isEmpty(startText)) {
                // bytes=-N 表示最后 N 个字节
                long suffixLength = Long.parseLong(endText);
                if (suffixLength <= 0) {
                    return null;
                }
                start = Math.max(0, totalSize - suffixLength);
                end = totalSize - 1;
            } else {
                start = Long.parseLong(startText);
                end = StringUtils.isEmpty(endText) ? totalSize - 1 : Long.parseLong(endText);
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (start < 0 || start >= totalSize || end < start) {
            return null;
        }
        return new long[]{start, Math.min(end, totalSize - 1)};
    }
}