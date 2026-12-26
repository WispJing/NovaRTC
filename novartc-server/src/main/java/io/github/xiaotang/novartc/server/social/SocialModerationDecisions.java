package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.social.SocialModerationCases.Target;
import io.github.xiaotang.novartc.server.social.SocialModerationCases.Ticket;
import lombok.RequiredArgsConstructor;
import org.apache.ibatis.session.SqlSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static io.github.xiaotang.novartc.server.social.constants.SocialModerationConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 审核、通知、动态失效和审计必须一起提交；管理员不直接指定作者或原帖。 */
@Service
@RequiredArgsConstructor
public class SocialModerationDecisions {
    private final SqlSession sql;
    private final SocialModerationCases cases;
    private final SocialNotices notices;
    private final SocialFanout fanout;
    private final SocialPolicy policy;

    public record Decision(String action, String reason) {}
    public record Restriction(Boolean enabled, Integer minutes, String reason) {}

    private String next(Ticket ticket, Target target, String action) {
        String before = target.status();
        if (REJECT.equals(action)) {
            // 已被作者删除的内容只能关闭工单，不能恢复、覆盖删除状态或追加处罚。
            return REVIEW.equals(ticket.kind()) && PENDING.equals(before) ? HIDDEN : before;
        }
        if (REPORT.equals(ticket.kind()) && HIDE.equals(action) && PUBLISHED.equals(before)) return HIDDEN;
        if (REVIEW.equals(ticket.kind()) && APPROVE.equals(action) && PENDING.equals(before)) return PUBLISHED;
        if (APPEAL.equals(ticket.kind()) && RESTORE.equals(action) && HIDDEN.equals(before)) return PUBLISHED;
        throw new ApplicationException(INVALID_DECISION);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void decide(long reportId, String operator, Decision input) {
        String reason = SocialModerationCases.reason(input.reason(), MAX_OPERATOR_REASON_LENGTH);
        Ticket ticket = cases.assigned(reportId, operator);
        Target target = cases.lockTarget(ticket.type(), ticket.targetId(), ticket.postId());
        String after = next(ticket, target, input.action());
        boolean changed = !after.equals(target.status());
        boolean rejected = REJECT.equals(input.action());
        if (changed) apply(ticket, target, after);
        sql.update(DECIDE, Map.of(ID, reportId, STATUS, rejected ? REJECTED : RESOLVED,
                ACTION, input.action(), REASON, reason, BEFORE, target.status(), AFTER, after));
        audit(operator, ticket, input.action(), target.status(), after, reason);

        // 举报者只能看到结案结果；审核员给作者的说明不得透传给举报者。
        if (REPORT.equals(ticket.kind())) {
            notices.add(ticket.reporter(), null, REPORT, null, null, REPORT_KEY + reportId,
                    (rejected ? REPORT_REJECTED : REPORT_RESOLVED).formatted(reportId));
        }
        if (changed || APPEAL.equals(ticket.kind())) {
            String label = switch (input.action()) {
                case APPROVE -> APPROVED;
                case RESTORE -> RESTORED;
                case HIDE -> CONTENT_HIDDEN;
                default -> APPEAL.equals(ticket.kind()) ? APPEAL_DENIED : REVIEW_DENIED;
            };
            notices.add(ticket.author(), null, MODERATION, null, null, MODERATION_KEY + reportId, REASON_MESSAGE.formatted(label, reason));
        }
    }

    private void apply(Ticket ticket, Target target, String after) {
        boolean publish = PUBLISHED.equals(after);
        Map<String, Object> change = Map.of(TARGET_ID, ticket.targetId(), BEFORE, target.status(), AFTER, after);
        if (POST.equals(ticket.type())) {
            if (sql.update(UPDATE_POST, change) != 1) throw SocialPolicy.unavailable();
            fanout.refresh(ticket.postId(), publish ? FEED : INVALIDATE);
        } else {
            if (publish) {
                // 送审后可能发生解除好友、删除根评论或原帖收窄，放行前重新判断。
                policy.requireReadable(ticket.author(), ticket.postId());
                if (target.rootId() != null) policy.requireComment(ticket.author(), target.rootId());
                if (!Boolean.TRUE.equals(sql.selectOne(FRIENDS_ONLY, Map.of(POST_ID, ticket.postId())))) {
                    throw SocialPolicy.unavailable();
                }
            }
            if (sql.update(UPDATE_COMMENT, change) != 1) throw SocialPolicy.unavailable();
            if (publish && REVIEW.equals(ticket.kind())) notices.comment(ticket.targetId());
            else fanout.refresh(ticket.postId(), publish ? REFRESH : INVALIDATE);
        }
    }

    /** 对已确认违规的内容作者禁发；到期自动失效，解除操作须指向原处罚工单。 */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void restrict(long reportId, String operator, Restriction input) {
        if (input.enabled() == null) throw new ApplicationException(INVALID_RESTRICTION);
        String reason = SocialModerationCases.reason(input.reason(), MAX_OPERATOR_REASON_LENGTH);
        Ticket ticket = cases.ticket(reportId);
        if (operator.equals(ticket.author()) || operator.equals(ticket.reporter())) throw new ApplicationException(OPERATOR_CONFLICT);
        if (input.enabled()) {
            if (input.minutes() == null || input.minutes() < MIN_RESTRICTION_MINUTES || input.minutes() > MAX_RESTRICTION_MINUTES) {
                throw new ApplicationException(INVALID_DURATION);
            }
            Target target = cases.lockTarget(ticket.type(), ticket.targetId(), ticket.postId());
            if (!HIDDEN.equals(ticket.after()) || !HIDDEN.equals(target.status())
                    || !(HIDE.equals(ticket.decision()) || (REVIEW.equals(ticket.kind()) && REJECT.equals(ticket.decision())))) {
                throw new ApplicationException(INVALID_RESTRICTION);
            }
            // 串行化同一作者不同工单的处罚，禁止覆盖另一个工单尚在生效的期限。
            Map<String, String> author = Map.of(USER_ID, ticket.author());
            if (sql.selectOne(LOCK_USER, author) == null) throw SocialPolicy.unavailable();
            if (Boolean.TRUE.equals(sql.selectOne(RESTRICTED, author))) throw new ApplicationException(ALREADY_RESTRICTED);
            sql.insert(ENABLE, Map.of(USER_ID, ticket.author(), REPORT_ID, reportId, HANDLER, operator,
                    REASON, reason, MINUTES, input.minutes()));
        } else {
            int count = sql.update(DISABLE, Map.of(USER_ID, ticket.author(), REPORT_ID, reportId, HANDLER, operator, REASON, reason));
            if (count != 1) throw new ApplicationException(NOT_RESTRICTED);
        }
        String label = input.enabled() ? RESTRICT_LABEL.formatted(input.minutes()) : RELEASE_LABEL;
        String message = REASON_MESSAGE.formatted(label, reason);
        audit(operator, ticket, RESTRICT, input.enabled() ? ALLOW_STATE : BLOCK, input.enabled() ? BLOCK : ALLOW_STATE, message);
        notices.add(ticket.author(), null, MODERATION, null, null, RESTRICT_KEY + UUID.randomUUID(), message);
    }

    private void audit(String operator, Ticket ticket, String action, String before, String after, String reason) {
        sql.insert(AUDIT, Map.of(HANDLER, operator, ACTION, action, TYPE, ticket.type(), TARGET_ID, Long.toString(ticket.targetId()),
                REASON, AUDIT_MESSAGE.formatted(ticket.id(), before, after, reason)));
    }
}
