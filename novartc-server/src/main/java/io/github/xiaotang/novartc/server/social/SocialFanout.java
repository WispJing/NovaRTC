package io.github.xiaotang.novartc.server.social;

import lombok.RequiredArgsConstructor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialNoticeConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 事件不包含正文。删除和收窄在原受众上失效，互动只刷新共同好友可见的视图。 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SocialFanout {
    private final SqlSessionTemplate db;
    private final SocialEvents events;
    private final SocialPolicy policy;

    record Audience(String author, String visibility) {}
    record Recipients(String author, String actor, String parent, boolean excludeMuted) {}

    public void refresh(long postId, String kind) {
        dispatch(postId, kind, null, null);
    }

    void interaction(long postId, String actor, String parent, String kind) {
        dispatch(postId, kind, actor, parent);
    }

    private void dispatch(long postId, String kind, String actor, String parent) {
        Audience post = db.selectOne(POST_AUDIENCE, Map.of(POST_ID, postId));
        if (post == null) throw SocialPolicy.unavailable();
        String target = Long.toString(postId);
        boolean publish = FEED.equals(kind);
        if (publish) events.send(post.author(), REFRESH, null);
        else events.send(post.author(), kind, target);
        if (!FRIENDS.equals(post.visibility())) return;
        List<String> recipients = db.selectList(RECIPIENTS, new Recipients(post.author(), actor, parent, publish));
        for (String recipient : recipients) {
            if (policy.enabledFor(recipient)) events.send(recipient, kind, target);
        }
    }
}
