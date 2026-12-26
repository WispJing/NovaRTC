package io.github.xiaotang.novartc.server.social.constants;

/**
 * 动态工单的接口、权限、MyBatis 查询、事件和业务提示。
 */
public final class SocialModerationConstants {
    private SocialModerationConstants() {
    }

    public static final int MAX_REPORT_REASON_LENGTH = 500;
    public static final int MAX_OPERATOR_REASON_LENGTH = 160;
    public static final int CASE_PAGE_SIZE = 20;
    public static final int MIN_RESTRICTION_MINUTES = 1;
    public static final int MAX_RESTRICTION_MINUTES = 525600;

    public static final String REPORT_ROOT = SocialValues.API_ROOT + "/report";
    public static final String CREATE_PATH = "/create";
    public static final String APPEAL_PATH = "/appeal";
    public static final String MINE_PATH = "/mine";
    public static final String REPORT_ADMIN_ROOT = SocialValues.ADMIN_ROOT + "/reports";
    public static final String CLAIM_PATH = "/{id}/claim";
    public static final String RELEASE_PATH = "/{id}/release";
    public static final String EVIDENCE_PATH = "/{id}/evidence";
    public static final String MEDIA_PATH = "/{id}/media/{mediaId}";
    public static final String DECISION_PATH = "/{id}/decision";
    public static final String RESTRICTION_PATH = "/{id}/restriction";
    public static final String PERM_VIEW = "social:case:view";
    public static final String PERM_HANDLE = "social:case:handle";
    public static final String PERM_EVIDENCE = "social:case:evidence";
    public static final String PERM_RESTRICT = "social:case:restrict";

    public static final String ID = "id";
    public static final String MEDIA_ID = "mediaId";
    public static final String STATUS = "status";
    public static final String CURSOR = "cursor";
    public static final String CREATED_AT = "createdAt";
    public static final String USER_ID = "userId";
    public static final String AUTHOR = "author";
    public static final String POST_ID = "postId";
    public static final String REPORT_ID = "reportId";
    public static final String TARGET_ID = "targetId";
    public static final String TYPE = "type";
    public static final String KIND = "kind";
    public static final String REASON = "reason";
    public static final String CAN_APPEAL = "canAppeal";
    public static final String HANDLER = "handler";
    public static final String BEFORE = "before";
    public static final String AFTER = "after";
    public static final String ACTION = "action";
    public static final String MINUTES = "minutes";
    public static final String MODULE = "social";
    public static final String REJECT = "REJECT";
    public static final String HIDE = "HIDE";
    public static final String APPROVE = "APPROVE";
    public static final String RESTORE = "RESTORE";
    public static final String RESTRICT = "RESTRICT";
    public static final String ALLOW_STATE = "ALLOW";
    public static final String USER_SCOPE = "report:mine:%s";
    public static final String ADMIN_SCOPE = "report:admin:%s:%s";
    public static final String REPORT_KEY = "report:";
    public static final String MODERATION_KEY = "moderation:";
    public static final String RESTRICT_KEY = "restrict:";
    public static final String TERMS = "${novartc.social.review-terms:刷单返利,代开发票,博彩代理,出售银行卡,裸聊勒索}";
    public static final String SEPARATOR = ",";
    public static final String IGNORED_SPACES = "[\\s\\p{Z}\\p{Cf}]+";
    public static final String EMPTY = "";

    public static final String RESTRICTION_MESSAGE = "当前账号已被限制发布动态或互动";
    public static final String INVALID_TARGET = "审核目标无效";
    public static final String PENDING_MESSAGE = "等待内容审核";
    public static final String INVALID_REASON = "请填写 1 至 %d 字的原因";
    public static final String INVALID_TYPE = "目标类型应为 POST 或 COMMENT";
    public static final String NO_APPEAL = "暂无可复核决定";
    public static final String INVALID_STATUS = "无效的工单状态";
    public static final String NOT_FOUND = "工单不存在";
    public static final String NOT_ASSIGNED = "请先领取未结案工单";
    public static final String RELEASE_DENIED = "不能退回此工单";
    public static final String CLAIM_DENIED = "不能领取此工单";
    public static final String INVALID_DECISION = "此决定不适用于当前工单或内容状态";
    public static final String REPORT_REJECTED = "举报工单 %s 未予采纳";
    public static final String REPORT_RESOLVED = "举报工单 %s 已处理";
    public static final String APPROVED = "审核通过";
    public static final String RESTORED = "复核通过，内容已恢复";
    public static final String CONTENT_HIDDEN = "内容已下架";
    public static final String APPEAL_DENIED = "复核未通过";
    public static final String REVIEW_DENIED = "审核未通过";
    public static final String OPERATOR_CONFLICT = "不能处置关联工单";
    public static final String INVALID_DURATION = "禁发期限应为 " + MIN_RESTRICTION_MINUTES + " 至 " + MAX_RESTRICTION_MINUTES + " 分钟";
    public static final String INVALID_RESTRICTION = "仅可对已确认下架的工单禁发";
    public static final String ALREADY_RESTRICTED = "该用户已有生效中的禁发策略";
    public static final String NOT_RESTRICTED = "该工单没有可解除的禁发策略";
    public static final String RESTRICT_LABEL = "限制动态发布与互动 %d 分钟";
    public static final String RELEASE_LABEL = "已解除动态禁发";
    public static final String REASON_MESSAGE = "%s：%s";
    public static final String AUDIT_MESSAGE = "工单 %s %s → %s：%s";
}
