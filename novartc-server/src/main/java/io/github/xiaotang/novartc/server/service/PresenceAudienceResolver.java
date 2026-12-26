package io.github.xiaotang.novartc.server.service;

import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * 解析在线状态事件的接收人，只通知相关好友和共同群成员。
 */
@Component
@RequiredArgsConstructor
public class PresenceAudienceResolver {
    private final UserRelationCacheService userRelationCacheService;

    public record Audience(Set<String> userIds, Map<String, Set<String>> groupMembers) {
    }

    /**
     * 复用同一份群成员快照，个人状态不通知本人，群在线人数包含本人。
     */
    public Audience resolve(String userId) {
        if (StringUtils.isBlank(userId)) {
            return new Audience(Set.of(), Map.of());
        }
        Set<String> audienceUserIds = new LinkedHashSet<>(userRelationCacheService.getFriendUserIds(userId));
        Map<String, Set<String>> groupMembers = new LinkedHashMap<>();

        for (String groupId : userRelationCacheService.getUserGroupIds(userId)) {
            Set<String> members = userRelationCacheService.getGroupMemberUserIds(groupId);
            groupMembers.put(groupId, members);
            for (String memberUserId : members) {
                if (StringUtils.isNotBlank(memberUserId) && !StringUtils.equals(userId, memberUserId)) {
                    audienceUserIds.add(memberUserId);
                }
            }
        }

        return new Audience(audienceUserIds, groupMembers);
    }
}
