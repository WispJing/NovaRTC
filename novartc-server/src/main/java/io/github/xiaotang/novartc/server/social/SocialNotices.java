package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import lombok.RequiredArgsConstructor;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialNoticeConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/** 持久通知的未读和明细始终复用同一权限条件，撤销后不能从角标泄漏互动。 */
@Service
@RequiredArgsConstructor
public class SocialNotices {
    private final SqlSessionTemplate db;
    private final SocialReader reader;
    private final SocialPage pages;
    private final SocialEvents events;
    private final SocialFanout fanout;

    public record Notice(String id, String kind, SocialReader.Person actor, String postId, String commentId,
                         boolean read, long createdAt, String reason) {}

    record NewNotice(String recipient, String actor, String kind, Long postId, Long commentId, String eventKey, String reason) {}
    record CommentTargets(String owner, String writer, long postId, String parent) {}
    record NoticeView(String id, String kind, String postId, String commentId, LocalDateTime readAt,
                      LocalDateTime createdAt, String reason, String actorId, String username, String avatar) {}

    @Transactional
    public void add(String recipient, String actor, String kind, Long postId, Long commentId, String eventKey, String reason) {
        if (recipient == null || recipient.equals(actor)) return;
        int count = db.insert(INSERT_NOTICE, new NewNotice(recipient, actor, kind, postId, commentId, eventKey, reason));
        if (count != 0) events.send(recipient, NOTICE, null);
    }

    /** 发布和审核放行共用同一入口，回复原帖作者时仅保留一条提醒。 */
    @Transactional
    public void comment(long id) {
        CommentTargets row = db.selectOne(COMMENT_TARGETS, Map.of(COMMENT_ID, id, STATUS, PUBLISHED));
        if (row == null) throw SocialPolicy.unavailable();
        String key = COMMENT_KEY + id;
        add(row.owner(), row.writer(), COMMENT, row.postId(), id, key, null);
        if (!row.owner().equals(row.parent())) add(row.parent(), row.writer(), REPLY, row.postId(), id, key, null);
        fanout.interaction(row.postId(), row.writer(), row.parent(), REFRESH);
    }

    public long unread(String viewer) {
        return db.selectOne(COUNT_UNREAD, Map.of(VIEWER, viewer));
    }

    public SocialPage.Page<Notice> list(String viewer, String cursor, int limit) {
        String scope = viewer + CURSOR_SCOPE;
        List<NoticeView> rows = db.selectList(LIST_NOTICES,
                Map.of(VIEWER, viewer, EDGE, pages.parse(scope, cursor).id(), TAKE, limit + 1));
        var page = pages.finish(scope, rows, limit, n -> new SocialPage.Boundary(0, Long.parseLong(n.id())));
        return new SocialPage.Page<>(page.items().stream().map(this::notice).toList(), page.nextCursor(), page.hasMore());
    }

    private Notice notice(NoticeView row) {
        var actor = row.actorId() == null ? null : reader.person(row.actorId(), row.username(), row.avatar());
        return new Notice(row.id(), row.kind(), actor, row.postId(), row.commentId(), row.readAt() != null,
                row.createdAt().toInstant(ZoneOffset.UTC).toEpochMilli(), row.reason());
    }

    @Transactional
    public void read(String viewer, List<String> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 100) throw new ApplicationException(SELECT_NOTICES);
        var params = Map.of(VIEWER, viewer, IDS, ids.stream().map(SocialPage::id).distinct().toList());
        if (db.update(MARK_READ, params) > 0) events.send(viewer, READ, null);
    }
}
