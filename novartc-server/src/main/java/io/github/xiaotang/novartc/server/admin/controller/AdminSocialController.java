package io.github.xiaotang.novartc.server.admin.controller;

import io.github.xiaotang.novartc.common.annotation.IgnoreResponseAdvice;
import io.github.xiaotang.novartc.server.admin.annotation.AdminPermission;
import io.github.xiaotang.novartc.server.config.AdminContextHolder;
import io.github.xiaotang.novartc.server.social.SocialMediaService;
import io.github.xiaotang.novartc.server.social.SocialModerationCases;
import io.github.xiaotang.novartc.server.social.SocialModerationDecisions;
import io.github.xiaotang.novartc.server.social.SocialPage;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.CACHE_POLICY;
import static io.github.xiaotang.novartc.server.social.constants.SocialModerationConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.OPEN;

/**
 * 后台按工单查证、处置；不提供好友动态搜索、全量列表或按对象键直接下载。
 */
@RestController
@RequestMapping(REPORT_ADMIN_ROOT)
@RequiredArgsConstructor
public class AdminSocialController {
    private final SocialModerationCases cases;
    private final SocialModerationDecisions decisions;
    private final SocialMediaService media;

    @GetMapping
    @AdminPermission(PERM_VIEW)
    public SocialPage.Page<Map<String, Object>> list(@RequestParam(value = STATUS, defaultValue = OPEN) String status,
                                                     @RequestParam(value = CURSOR, required = false) String cursor) {
        return cases.list(AdminContextHolder.getUserId(), status, cursor);
    }

    @PostMapping(CLAIM_PATH)
    @AdminPermission(PERM_HANDLE)
    public void claim(@PathVariable(ID) String id) {
        cases.claim(SocialPage.id(id), AdminContextHolder.getUserId(), false, false);
    }

    @PostMapping(RELEASE_PATH)
    @AdminPermission(PERM_HANDLE)
    public void release(@PathVariable(ID) String id) {
        cases.claim(SocialPage.id(id), AdminContextHolder.getUserId(), true, AdminContextHolder.isSuperAdmin());
    }

    @GetMapping(EVIDENCE_PATH)
    @AdminPermission(PERM_EVIDENCE)
    public SocialModerationCases.Evidence evidence(@PathVariable(ID) String id, HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CACHE_POLICY);
        return cases.evidence(SocialPage.id(id), AdminContextHolder.getUserId());
    }

    @IgnoreResponseAdvice
    @GetMapping(MEDIA_PATH)
    @AdminPermission(PERM_EVIDENCE)
    public void media(@PathVariable(ID) String id, @PathVariable(MEDIA_ID) String mediaId,
                      HttpServletResponse response) throws IOException {
        String postId = cases.evidencePost(SocialPage.id(id), AdminContextHolder.getUserId());
        media.streamEvidence(postId, SocialPage.id(mediaId), response);
    }

    @PostMapping(DECISION_PATH)
    @AdminPermission(PERM_HANDLE)
    public void decide(@PathVariable(ID) String id, @RequestBody SocialModerationDecisions.Decision input) {
        decisions.decide(SocialPage.id(id), AdminContextHolder.getUserId(), input);
    }

    @PostMapping(RESTRICTION_PATH)
    @AdminPermission(PERM_RESTRICT)
    public void restrict(@PathVariable(ID) String id, @RequestBody SocialModerationDecisions.Restriction input) {
        decisions.restrict(SocialPage.id(id), AdminContextHolder.getUserId(), input);
    }
}
