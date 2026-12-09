package io.github.xiaotang.novartc.server.hermes.control;

import io.github.xiaotang.novartc.server.config.UserContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** /api/** 已由现有 TokenInterceptor 登录保护，身份只来自服务端线程上下文。 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/hermes/groups/{chatId}/policy")
public class HermesPolicyController {
    private final HermesAccessService access;

    @GetMapping
    public HermesAccessService.PolicyView get(@PathVariable("chatId") String chatId) {
        access.requireMember(chatId, UserContextHolder.getUserId());
        return access.view(chatId);
    }

    @PutMapping
    public HermesAccessService.PolicyView update(@PathVariable("chatId") String chatId, @RequestBody GroupUpdate request) {
        access.requirePolicyManager(chatId, UserContextHolder.getUserId(), request);
        access.updatePolicy(chatId, request);
        return access.view(chatId);
    }
}
