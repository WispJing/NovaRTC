package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.mapper.SocialModerationMapper;
import io.github.xiaotang.novartc.server.social.SocialModerationController.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static io.github.xiaotang.novartc.server.social.constants.SocialModerationConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/**
 * 工单收件、复核与证据访问。列表不包含私密正文，查证权限必须绑定正在办理的工单。
 */
@Service
@RequiredArgsConstructor
public class SocialModerationCases {
    private final SocialModerationMapper moderationMapper;
    private final SocialPolicy policy;
    private final SocialPage pages;

    public record Evidence(String kind, String reason, String status, String body, List<String> mediaIds,
                           String targetType) {
    }

    public record Ticket(String id, String kind, String reporter, String type, String targetId, String postId,
                         String author, String status, String handler, String reason, String decision, String after) {
    }

    public record Target(String author, String status, String body, String rootId) {
    }

    static String reason(String input, int max) {
        String value = input == null ? EMPTY : input.strip();
        if (value.isBlank() || value.codePointCount(0, value.length()) > max) {
            throw new ApplicationException(INVALID_REASON.formatted(max));
        }
        return value;
    }

    // 始终先锁原帖、再锁评论，与编辑/删除路径使用同一顺序。
    Target lockTarget(String type, String targetId, String postId) {
        Target post = moderationMapper.lockPost(postId);
        if (post == null) throw SocialPolicy.unavailable();
        if (POST.equals(type)) return post;
        Target comment = moderationMapper.lockComment(targetId, postId);
        if (comment == null) throw SocialPolicy.unavailable();
        return comment;
    }

    /**
     * 同人同目标重复提交返回现有工单。复核只能引用当前下架决定，不能借此枚举别人的私密内容。
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String, String> submit(String userId, Report input, boolean appeal) {
        String type = input.targetType();
        String targetId = SocialPage.id(input.targetId());
        if (!POST.equals(type) && !COMMENT.equals(type)) throw new ApplicationException(INVALID_TYPE);
        String postId = POST.equals(type) ? targetId : moderationMapper.commentPost(targetId);
        if (postId == null) throw SocialPolicy.unavailable();
        Target target = lockTarget(type, targetId, postId);
        String reason = reason(input.reason(), MAX_REPORT_REASON_LENGTH);
        String parent = null;
        if (appeal) {
            if (!userId.equals(target.author()) || !HIDDEN.equals(target.status())) throw SocialPolicy.unavailable();
            parent = moderationMapper.appealParent(userId, type, targetId);
            if (parent == null) throw new ApplicationException(NO_APPEAL);
        } else {
            if (POST.equals(type)) policy.requireReadable(userId, postId);
            else policy.requireComment(userId, targetId);
            if (!PUBLISHED.equals(target.status()) || userId.equals(target.author())) throw SocialPolicy.unavailable();
        }
        var submission = new SocialModerationMapper.Submission(StringUtil.uuid32(), userId, type, targetId, postId,
                target.author(), appeal ? APPEAL : REPORT, reason, parent);
        String existing = moderationMapper.existing(submission);
        if (existing != null) return Map.of(REPORT_ID, existing);
        moderationMapper.submit(submission);
        return Map.of(REPORT_ID, submission.reportId());
    }

    private SocialPage.Page<Map<String, Object>> page(String scope, List<Map<String, Object>> rows) {
        return pages.finish(scope, rows, CASE_PAGE_SIZE, row -> new SocialPage.Boundary(
                Instant.parse((String) row.get(CREATED_AT)).toEpochMilli(), (String) row.get(REPORT_ID)));
    }

    /**
     * 被举报人只看实际下架决定，不返回举报者身份或举报理由。
     */
    public SocialPage.Page<Map<String, Object>> mine(String userId, String before) {
        String scope = USER_SCOPE.formatted(userId);
        var edge = pages.parse(scope, before);
        List<Map<String, Object>> rows = moderationMapper.mine(userId, edge.timestamp(), edge.id());
        for (Map<String, Object> row : rows) {
            Object value = row.get(CAN_APPEAL);
            row.put(CAN_APPEAL, Boolean.TRUE.equals(value) || (value instanceof Number flag && flag.intValue() == 1));
        }
        return page(scope, rows);
    }

    public SocialPage.Page<Map<String, Object>> list(String operator, String status, String before) {
        if (!Set.of(OPEN, PROCESSING, RESOLVED, REJECTED).contains(status))
            throw new ApplicationException(INVALID_STATUS);
        String scope = ADMIN_SCOPE.formatted(operator, status);
        var edge = pages.parse(scope, before);
        return page(scope, moderationMapper.list(status, edge.timestamp(), edge.id()));
    }

    Ticket ticket(String reportId) {
        Ticket ticket = moderationMapper.lockTicket(reportId);
        if (ticket == null) throw new ApplicationException(NOT_FOUND);
        return ticket;
    }

    Ticket assigned(String reportId, String operator) {
        Ticket ticket = ticket(reportId);
        if (!PROCESSING.equals(ticket.status()) || !operator.equals(ticket.handler()))
            throw new ApplicationException(NOT_ASSIGNED);
        return ticket;
    }

    @Transactional
    public void claim(String reportId, String operator, boolean release, boolean supervisor) {
        Ticket ticket = ticket(reportId);
        if (release) {
            if (!PROCESSING.equals(ticket.status()) || (!supervisor && !operator.equals(ticket.handler()))) {
                throw new ApplicationException(RELEASE_DENIED);
            }
        } else if (!OPEN.equals(ticket.status()) || operator.equals(ticket.reporter()) || operator.equals(ticket.author())) {
            throw new ApplicationException(CLAIM_DENIED);
        }
        moderationMapper.assign(reportId, release ? OPEN : PROCESSING, release ? null : operator);
    }

    @Transactional
    public Evidence evidence(String reportId, String operator) {
        Ticket ticket = assigned(reportId, operator);
        Target target = lockTarget(ticket.type(), ticket.targetId(), ticket.postId());
        List<String> mediaIds = POST.equals(ticket.type()) ? moderationMapper.evidenceMedia(ticket.postId()) : List.of();
        return new Evidence(ticket.kind(), ticket.reason(), target.status(), target.body(), mediaIds, ticket.type());
    }

    @Transactional
    public String evidencePost(String reportId, String operator) {
        Ticket ticket = assigned(reportId, operator);
        if (!POST.equals(ticket.type())) throw SocialPolicy.unavailable();
        return ticket.postId();
    }
}
