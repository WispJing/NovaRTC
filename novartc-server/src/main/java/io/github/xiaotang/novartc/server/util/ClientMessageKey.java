package io.github.xiaotang.novartc.server.util;

import io.github.xiaotang.novartc.common.exception.ApplicationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * 发送和结果核对共用同一集合内的幂等键；同一发送者跨会话也不能复用客户端 ID。
 */
public final class ClientMessageKey {
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9_-]{1,128}");

    private ClientMessageKey() {
    }

    public static String documentId(String senderId, String clientMessageId) {
        if (clientMessageId == null || !VALID_ID.matcher(clientMessageId).matches()) {
            throw new ApplicationException("无效的客户端消息标识");
        }
        return "client-" + sha256((senderId + "\n" + clientMessageId).getBytes(StandardCharsets.UTF_8));
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
