package io.github.xiaotang.novartc.server.hermes.control;

import io.github.xiaotang.novartc.common.exception.BusinessException;
import io.github.xiaotang.novartc.common.result.ResultCode;
import io.github.xiaotang.novartc.server.config.UserContextHolder;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.hermes.memory.MemoryPort;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.hermes.state.HermesStateService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 当前登录人身份只从已校验 Token 上下文获取，绝不接受浏览器自报 speakerId。 */
@RestController
@RequestMapping("/api/hermes/groups/{chatId}/memory")
@RequiredArgsConstructor
public class HermesMemoryController {
    private static final Logger log = LoggerFactory.getLogger(HermesMemoryController.class);
    private final HermesAccessService access;
    private final HermesProperties properties;
    private final MemoryPort memory;
    private final IMMessageRepository messages;
    private final HermesStateService state;

    public record Consent(Boolean optOut) { }
    public record Confirmation(String confirmation) { }
    public record PrivacyView(boolean optOut, boolean groupMemoryBlocked) { }

    @GetMapping("/privacy")
    public PrivacyView privacy(@PathVariable String chatId) {
        String userId = actor(chatId);
        return new PrivacyView(access.optedOut(chatId, userId), access.memoryBlocked(chatId));
    }

    @PostMapping("/privacy")
    public PrivacyView privacy(@PathVariable String chatId, @RequestBody Consent request) {
        String userId = actor(chatId);
        if (request == null || request.optOut() == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "必须明确指定记忆偏好");
        }
        String owner = controlLock(chatId);
        try {
            String operation = access.beginPrivacy(chatId, userId);
            // 退出可在功能关闭时仅持久记录；恢复必须同步远端成功。
            if (properties.getMemory().isEnabled()) {
                memory.setOptOut(scope(chatId), userId, request.optOut(), operationDeadline());
            } else if (!request.optOut()) {
                requireMemory();
            }
            requireControlOwner(chatId, owner);
            access.finishPrivacy(chatId, userId, operation, request.optOut());
            log.info("Hermes privacy updated: optOut={}", request.optOut());
            return privacy(chatId);
        } finally {
            state.releaseControl(chatId, owner);
        }
    }

    @GetMapping("/mine")
    public List<MemoryPort.Entry> mine(@PathVariable String chatId) {
        String userId = actor(chatId);
        requireMemory();
        if (access.optedOut(chatId, userId) || access.memoryBlocked(chatId)) return List.of();
        return memory.list(scope(chatId), userId, deadline()).stream().filter(entry -> {
            if (!userId.equals(entry.speakerId()) || entry.sourceMessageIds().isEmpty()) return false;
            return entry.sourceMessageIds().stream().allMatch(id -> {
                IMMessage source = messages.findByMessageId(id);
                return source != null && chatId.equals(source.getChatId()) && userId.equals(source.getSenderId())
                        && !Boolean.TRUE.equals(source.getRecalled());
            });
        }).toList();
    }

    @PostMapping("/mine/delete")
    public void deleteMine(@PathVariable String chatId, @RequestBody Confirmation request) {
        String userId = actor(chatId);
        confirm(request, "DELETE_MY_MEMORY");
        String owner = controlLock(chatId);
        try {
            // 删除同时退出；跨服务失败也保留持久拒绝状态。
            String operation = access.beginPrivacy(chatId, userId);
            requireMemory();
            long end = operationDeadline();
            memory.setOptOut(scope(chatId), userId, true, end);
            memory.deleteSpeaker(scope(chatId), userId, end);
            requireControlOwner(chatId, owner);
            access.finishPrivacy(chatId, userId, operation, true);
            log.info("Hermes own memory logical deletion completed");
        } finally {
            state.releaseControl(chatId, owner);
        }
    }

    @PostMapping("/clear")
    public void clear(@PathVariable String chatId, @RequestBody Confirmation request) {
        access.requireManager(chatId, UserContextHolder.getUserId());
        confirm(request, "CLEAR_GROUP_MEMORY");
        if (!properties.getGroups().containsKey(chatId)) throw new BusinessException(ResultCode.FORBIDDEN);
        requireMemory();
        String owner = controlLock(chatId);
        try {
            String operation = access.beginMemoryClear(chatId);
            memory.clear(scope(chatId), operationDeadline());
            requireControlOwner(chatId, owner);
            access.finishMemoryClear(chatId, operation);
            log.info("Hermes group memory logically cleared");
        } finally {
            state.releaseControl(chatId, owner);
        }
    }

    private String actor(String chatId) {
        String userId = UserContextHolder.getUserId();
        access.requireMember(chatId, userId);
        if (!properties.getGroups().containsKey(chatId)) throw new BusinessException(ResultCode.FORBIDDEN);
        return userId;
    }

    private void requireMemory() {
        if (!properties.getMemory().isEnabled()) throw new BusinessException(ResultCode.PARAM_ERROR.code(), "Hermes 记忆服务未启用");
    }

    private void confirm(Confirmation request, String expected) {
        if (request == null || !expected.equals(request.confirmation()))
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "请确认记忆删除操作");
    }

    private MemoryPort.Scope scope(String chatId) {
        return new MemoryPort.Scope(properties.getEnvironment(), properties.getBotId(), chatId);
    }

    private String controlLock(String chatId) {
        String owner = state.acquireControl(chatId);
        if (owner == null) throw new BusinessException(ResultCode.PARAM_ERROR.code(), "记忆控制繁忙，请稍后重试");
        return owner;
    }

    private void requireControlOwner(String chatId, String owner) {
        if (!state.ownsControl(chatId, owner))
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "操作租约失效，隐私屏蔽保持不变");
    }

    private long operationDeadline() {
        // 一个操作的所有远程调用共享 deadline，总时间必须明显短于控制锁租期。
        return System.currentTimeMillis() + Math.min(properties.getRuntime().getDeadlineSeconds(),
                Math.max(1, properties.getRuntime().getLeaseSeconds() - 10)) * 1000L;
    }

    private long deadline() {
        return System.currentTimeMillis() + properties.getMemory().getTimeoutSeconds() * 1000L;
    }
}
