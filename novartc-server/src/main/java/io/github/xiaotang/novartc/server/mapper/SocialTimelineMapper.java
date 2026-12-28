package io.github.xiaotang.novartc.server.mapper;

import io.github.xiaotang.novartc.server.social.SocialReader.*;
import io.github.xiaotang.novartc.server.social.SocialSync.Position;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;

/**
 * 动态可见性、时间线及互动查询。
 */
public interface SocialTimelineMapper {
    boolean canSeeProfile(@Param(VIEWER) String viewer, @Param(OWNER) String owner);

    boolean canRead(@Param(VIEWER) String viewer, @Param(ID) String postId);

    boolean canReceiveFeed(@Param(VIEWER) String viewer, @Param(ID) String postId);

    boolean canReadComment(@Param(VIEWER) String viewer, @Param(ID) String commentId);

    List<Row> feed(FeedQuery query);

    Row detail(@Param(VIEWER) String viewer, @Param(ID) String postId);

    Position feedPosition(@Param(VIEWER) String viewer, @Param(ID) String id);

    Position noticePosition(@Param(VIEWER) String viewer, @Param(ID) String id);

    List<MediaRow> media(@Param(IDS) List<String> ids);

    List<LikePreview> likePreview(@Param(VIEWER) String viewer, @Param(IDS) List<String> ids);

    List<CommentRow> commentPreview(@Param(VIEWER) String viewer, @Param(IDS) List<String> ids);

    List<CommentRow> comments(@Param(VIEWER) String viewer, @Param(POST_ID) String postId,
                              @Param(PARENT) String parent, @Param(TS) LocalDateTime ts,
                              @Param(EDGE) String edge, @Param(TAKE) int take);

    List<LikeRow> likes(@Param(VIEWER) String viewer, @Param(POST_ID) String postId,
                        @Param(TS) LocalDateTime ts, @Param(EDGE) String edge, @Param(TAKE) int take);

    List<PreferenceRow> preferences(@Param(VIEWER) String viewer, @Param(TS) LocalDateTime ts,
                                    @Param(EDGE) String edge, @Param(TAKE) int take);
}
