package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.server.config.UserContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialModerationConstants.*;

/**
 * 普通用户只能提交本人可见内容、复核本人内容及查看自己的工单。
 */
@RestController
@RequestMapping(REPORT_ROOT)
@RequiredArgsConstructor
public class SocialModerationController {
    private final SocialModerationCases cases;

    public record Report(String targetType, String targetId, String reason) {
    }

    public record Cursor(String cursor) {
    }

    @PostMapping(CREATE_PATH)
    public Map<String, String> create(@RequestBody Report input) {
        return cases.submit(UserContextHolder.getUserId(), input, false);
    }

    @PostMapping(APPEAL_PATH)
    public Map<String, String> appeal(@RequestBody Report input) {
        return cases.submit(UserContextHolder.getUserId(), input, true);
    }

    @PostMapping(MINE_PATH)
    public SocialPage.Page<Map<String, Object>> mine(@RequestBody Cursor input) {
        return cases.mine(UserContextHolder.getUserId(), input.cursor());
    }
}
