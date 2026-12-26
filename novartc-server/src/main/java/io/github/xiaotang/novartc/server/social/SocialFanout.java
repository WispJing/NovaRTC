package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.server.mapper.SocialNoticeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 事件不包含正文。删除和收窄在原受众上失效，互动只刷新共同好友可见的视图。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SocialFanout {
    private final SocialNoticeMapper noticeMapper;
    private final SocialEvents events;
    private final SocialPolicy policy;

    public record Audience(String author, String visibility) {}
    public record Recipients(String author, String actor, String parent, boolean excludeMuted) {}

    public void refresh(String postId, String kind) {
        dispatch(postId, kind, null, null);
    }

    void interaction(String postId, String actor, String parent, String kind) {
        dispatch(postId, kind, actor, parent);
    }

    private void dispatch(String postId, String kind, String actor, String parent) {
        Audience post = noticeMapper.postAudience(postId);
        if (post == null) throw SocialPolicy.unavailable();
        boolean publish = FEED.equals(kind);
        if (publish) events.send(post.author(), REFRESH, null);
        else events.send(post.author(), kind, postId);
        if (!FRIENDS.equals(post.visibility())) return;
        List<String> recipients = noticeMapper.recipients(new Recipients(post.author(), actor, parent, publish));
        for (String recipient : recipients) {
            if (policy.enabledFor(recipient)) events.send(recipient, kind, postId);
        }
    }
}
