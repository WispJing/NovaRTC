package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.server.queue.common.UserRouteService;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 按用户而非连接统计群在线人数，仅向在线群成员投递快照。
 */
@Service
@RequiredArgsConstructor
public class GroupPresenceService {
    private final UserRouteService userRouteService;
    private final RealtimeEventService realtimeEventService;

    /**
     * 群成员变更时也使用此口径，多个实例同时在线只计算一次。
     */
    public Set<String> onlineMemberIds(Collection<String> memberIds) {
        return memberIds.stream()
                .filter(StringUtils::isNotBlank)
                .distinct()
                .filter(id -> !userRouteService.getUserInstances(id).isEmpty())
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * 由在线状态线程池调用，共同群重叠的用户只查一次路由。
     */
    public void broadcast(Map<String, Set<String>> groupMembers) {
        if (groupMembers.isEmpty()) return;
        Set<String> members = new LinkedHashSet<>();
        groupMembers.values().forEach(members::addAll);
        Set<String> online = onlineMemberIds(members);
        groupMembers.forEach((groupId, ids) -> {
            var targets = ids.stream().filter(online::contains).toList();
            var payload = Map.of("groupId", groupId, "onlineCount", targets.size());
            targets.forEach(id -> realtimeEventService.send(id, "groupPresence", payload));
        });
    }
}
