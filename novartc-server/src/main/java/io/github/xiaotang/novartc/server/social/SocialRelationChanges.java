package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.server.mapper.SocialRelationMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static io.github.xiaotang.novartc.server.social.constants.SocialValues.INVALIDATE;

/** 好友关系变化后，双方的第三人视图、共同好友看到的双方帖子互动均需重新鉴权。 */
@Service
@RequiredArgsConstructor
public class SocialRelationChanges {
    private final SocialRelationMapper relations;
    private final SocialEvents events;

    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(String first, String second) {
        // 不从变更后的好友列表反推原受众；失效消息不包含关系、用户或帖子详情。
        events.send(first, INVALIDATE, null);
        events.send(second, INVALIDATE, null);
        for (String viewer : relations.mutualViewers(first, second)) {
            events.send(viewer, INVALIDATE, null);
        }
    }
}
