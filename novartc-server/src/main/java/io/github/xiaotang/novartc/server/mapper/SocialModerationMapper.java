package io.github.xiaotang.novartc.server.mapper;

import io.github.xiaotang.novartc.server.social.SocialModerationCases.Target;
import io.github.xiaotang.novartc.server.social.SocialModerationCases.Ticket;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialModerationConstants.*;

/**
 * 动态审核工单、处罚与审计。
 */
public interface SocialModerationMapper {
    record Submission(String reportId, String userId, String type, String targetId, String postId,
                      String author, String kind, String reason, String parent) {
    }

    boolean restricted(@Param(USER_ID) String userId);

    int queue(@Param(REPORT_ID) String reportId, @Param(TYPE) String type, @Param(TARGET_ID) String targetId,
              @Param(AUTHOR) String author, @Param(KIND) String kind, @Param(REASON) String reason);

    Target lockPost(@Param(POST_ID) String postId);

    Target lockComment(@Param(TARGET_ID) String targetId, @Param(POST_ID) String postId);

    String commentPost(@Param(TARGET_ID) String targetId);

    String appealParent(@Param(USER_ID) String userId, @Param(TYPE) String type, @Param(TARGET_ID) String targetId);

    String existing(Submission submission);

    int submit(Submission submission);

    List<Map<String, Object>> mine(@Param(USER_ID) String userId, @Param(CREATED_AT) LocalDateTime createdAt,
                                   @Param(CURSOR) String cursor);

    List<Map<String, Object>> list(@Param(STATUS) String status, @Param(CREATED_AT) LocalDateTime createdAt,
                                   @Param(CURSOR) String cursor);

    Ticket lockTicket(@Param(ID) String id);

    int assign(@Param(ID) String id, @Param(STATUS) String status, @Param(HANDLER) String handler);

    List<String> evidenceMedia(@Param(POST_ID) String postId);

    int decide(@Param(ID) String id, @Param(STATUS) String status, @Param(ACTION) String action,
               @Param(REASON) String reason, @Param(BEFORE) String before, @Param(AFTER) String after);

    int updatePost(@Param(TARGET_ID) String targetId, @Param(BEFORE) String before, @Param(AFTER) String after);

    Boolean friendsOnly(@Param(POST_ID) String postId);

    int updateComment(@Param(TARGET_ID) String targetId, @Param(BEFORE) String before, @Param(AFTER) String after);

    String lockUser(@Param(USER_ID) String userId);

    int enable(@Param(USER_ID) String userId, @Param(REPORT_ID) String reportId, @Param(HANDLER) String handler,
               @Param(REASON) String reason, @Param(MINUTES) int minutes);

    int disable(@Param(USER_ID) String userId, @Param(REPORT_ID) String reportId, @Param(HANDLER) String handler,
                @Param(REASON) String reason);

    int audit(@Param(ID) String id, @Param(HANDLER) String handler, @Param(ACTION) String action,
              @Param(TYPE) String type, @Param(TARGET_ID) String targetId, @Param(REASON) String reason);
}
