package io.github.xiaotang.novartc.server.mapper;

import io.github.xiaotang.novartc.server.social.SocialWriter.Authors;
import io.github.xiaotang.novartc.server.social.SocialWriter.Post;
import io.github.xiaotang.novartc.server.social.SocialWriter.Prior;

import java.time.LocalDateTime;

/**
 * 动态写入、幂等检查和通知失效。新增记录的主键由业务层生成。
 */
public interface SocialWriteMapper {
    record RequestKey(String author, String requestId) {
    }

    record Reaction(String postId, String viewer) {
    }

    record NewLike(String id, String postId, String viewer) {
    }

    record NoticeKey(String recipient, String key) {
    }

    record ThreadKey(String postId, String commentId) {
    }

    record Preference(String viewer, String target, boolean block) {
    }

    record NewPreference(String id, String viewer, String target, boolean block) {
    }

    record NewPost(String id, String author, String body, String visibility, String status, String requestId,
                   String hash) {
    }

    record NewComment(String id, String postId, String author, String rootId, String body, String status,
                      String requestId, String hash) {
    }

    String lockAuthor(String author);

    Prior priorPost(RequestKey key);

    Prior priorComment(RequestKey key);

    int createPost(NewPost post);

    LocalDateTime publishedTime(String postId);

    Post lockPost(String postId);

    int deletePost(String postId);

    int invalidateNotices(String postId);

    record VisibilityChange(String postId, String visibility) {
    }

    int updateVisibility(VisibilityChange change);

    boolean liked(Reaction reaction);

    int setLike(NewLike reaction);

    int cancelLike(Reaction reaction);

    int invalidateLike(NoticeKey key);

    String lockRoot(ThreadKey thread);

    int createComment(NewComment comment);

    String commentPost(String commentId);

    Authors commentAuthors(ThreadKey thread);

    int deleteComments(ThreadKey thread);

    int invalidateComments(ThreadKey thread);

    String targetUser(String target);

    int enablePreference(NewPreference preference);

    int disablePreference(Preference preference);
}
