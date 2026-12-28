package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.server.mapper.SocialEventMapper;
import io.github.xiaotang.novartc.server.mapper.SocialTimelineMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

import static io.github.xiaotang.novartc.server.social.constants.SocialEventConstants.EVENT_KINDS;
import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.EMPTY;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/**
 * 版本用于补偿丢失的事件，已查看边界仅用于提示，不参与授权或写入已读状态。
 */
@Service
@RequiredArgsConstructor
public class SocialSync {
    private final SocialEventMapper events;
    private final SocialTimelineMapper timeline;
    private final SocialNotices notices;

    public record Request(Map<String, String> versions, String seenPostId, Long seenPostAt,
                          String seenNoticeId, Long seenNoticeAt) {
    }

    public record Snapshot(Map<String, String> versions, List<String> changed, long unread,
                           String latestPostId, String latestNoticeId, boolean feedUpdated, boolean noticeUpdated) {
    }

    public record Position(String id, LocalDateTime positionTime) {
        long millis() {
            return positionTime.toInstant(ZoneOffset.UTC).toEpochMilli();
        }
    }

    /** 同一数据库快照读取版本、可见栏目和有效未读，避免把旧结果标为已追平。 */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Snapshot snapshot(String viewer, Request input) {
        Request request = input == null ? new Request(null, null, null, null, null) : input;
        Map<String, String> previous = request.versions() == null ? Map.of() : request.versions();
        Map<String, String> versions = new TreeMap<>();
        String zero = Long.toString(0);
        EVENT_KINDS.forEach(kind -> versions.put(kind, zero));
        for (var head : events.heads(viewer)) {
            if (EVENT_KINDS.contains(head.kind())) versions.put(head.kind(), Long.toString(head.version()));
        }
        List<String> changed = versions.keySet().stream()
                .filter(kind -> !versions.get(kind).equals(previous.getOrDefault(kind, zero))).toList();
        Position feed = timeline.feedPosition(viewer, null);
        Position notice = timeline.noticePosition(viewer, null);
        return new Snapshot(versions, changed, notices.unread(viewer),
                feed == null ? EMPTY : feed.id(), notice == null ? EMPTY : notice.id(),
                updated(feed, request.seenPostId(), request.seenPostAt(), changed.contains(FEED),
                        id -> timeline.feedPosition(viewer, id)),
                updated(notice, request.seenNoticeId(), request.seenNoticeAt(), changed.contains(NOTICE),
                        id -> timeline.noticePosition(viewer, id)));
    }

    // 与列表的 (UTC 毫秒, ID) 排序一致。已查看记录被删除或撤权时，不把回退的旧记录当作更新。
    private boolean updated(Position latest, String id, Long time, boolean changed, Function<String, Position> lookup) {
        if (latest == null) return false;
        if (id == null || !SOCIAL_ID_PATTERN.matcher(id).matches()) return true;
        if (latest.id().equals(id)) return false;
        if (time == null || time <= 0) {
            // 兼容旧客户端仅持久化 ID 的情况；无法重新定位时按栏目版本补偿。
            Position seen = lookup.apply(id);
            if (seen == null) return changed;
            time = seen.millis();
        }
        long current = latest.millis();
        return current > time || (current == time && latest.id().compareTo(id) > 0);
    }
}
