package io.github.xiaotang.novartc.server.mapper;

import io.github.xiaotang.novartc.server.social.SocialFanout.Audience;
import io.github.xiaotang.novartc.server.social.SocialFanout.Recipients;
import io.github.xiaotang.novartc.server.social.SocialNotices.CommentTargets;
import io.github.xiaotang.novartc.server.social.SocialNotices.NewNotice;
import io.github.xiaotang.novartc.server.social.SocialNotices.NoticeView;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

import static io.github.xiaotang.novartc.server.social.constants.SocialNoticeConstants.*;

/**
 * 动态通知及事件接收人查询。
 */
public interface SocialNoticeMapper {
    Audience postAudience(@Param(POST_ID) String postId);

    List<String> recipients(Recipients query);

    int insertNotice(NewNotice notice);

    CommentTargets commentTargets(@Param(COMMENT_ID) String commentId, @Param(STATUS) String status);

    long countUnread(@Param(VIEWER) String viewer);

    List<NoticeView> listNotices(@Param(VIEWER) String viewer, @Param(TS) LocalDateTime ts,
                                 @Param(EDGE) String edge, @Param(TAKE) int take);

    int markRead(@Param(VIEWER) String viewer, @Param(IDS) List<String> ids);
}
