package io.github.xiaotang.novartc.server.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.entity.mysql.ImFriend;
import io.github.xiaotang.novartc.server.mapper.ImFriendMapper;
import io.github.xiaotang.novartc.server.mapper.SocialRelationMapper;
import io.github.xiaotang.novartc.server.service.IImFriendService;
import io.github.xiaotang.novartc.server.service.UserRelationCacheService;
import io.github.xiaotang.novartc.server.social.SocialRelationChanges;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 好友关系服务实现，提供好友关系的基础数据操作能力。
 */
@Service
@RequiredArgsConstructor
public class ImFriendServiceImpl extends ServiceImpl<ImFriendMapper, ImFriend> implements IImFriendService {
    private final SocialRelationMapper relations;
    private final UserRelationCacheService cache;
    private final SocialRelationChanges changes;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void establishPair(String first, String second, String requestId) {
        relations.establishPair(new SocialRelationMapper.Pair(StringUtil.uuid32(), StringUtil.uuid32(), first, second, requestId));
        changed(first, second);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removePair(String owner, String target) {
        if (StringUtils.isAnyBlank(owner, target) || owner.equalsIgnoreCase(target)) {
            throw new ApplicationException("无效的好友关系");
        }
        // 数据库比较不区分大小写；事件水位、Redis 键和在线路由必须使用库内原始 ID。
        String friendId = relations.canonicalUserId(target);
        if (friendId != null && !owner.equals(friendId) && relations.removePair(owner, friendId) > 0) {
            changed(owner, friendId);
        }
    }

    private void changed(String first, String second) {
        changes.changed(first, second);
        cache.rebuildUserRelationsCachesAfterCommit(List.of(first, second));
    }
}
