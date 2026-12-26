package io.github.xiaotang.novartc.server.mapper;

import io.github.xiaotang.novartc.server.social.SocialEvents.Event;

import java.util.List;

/**
 * 动态发件箱批量入队、租约领取、版本分配与重试。
 */
public interface SocialEventMapper {
    record Target(String recipient, String kind, String postId) {
    }

    record NewEvent(String id, Target target) {
    }

    record Enqueue(List<NewEvent> rows, String pending) {
    }

    record Cursor(String id, String recipient, String kind, String state) {
    }

    record Result(Event event, String state, String pending) {
    }

    record Lookup(String id, String pending) {
    }

    record Page(String after, String pending, int size) {
    }

    record Replay(String id, String pending, String dead) {
    }

    int enqueue(Enqueue batch);

    List<String> pendingIds(Page page);

    String lockedState(String id);

    Event lockEvent(Lookup lookup);

    int bumpCursor(Cursor cursor);

    long getVersion(Cursor cursor);

    int claim(Event event);

    int defer(Result result);

    int complete(Result result);

    int replay(Replay replay);

    int archive(String sent);
}
