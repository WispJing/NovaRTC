package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.server.config.UserContextHolder;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.SocialPage.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialTimelineConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.API_ROOT;

/**
 * 动态用户接口；所有身份均取自 IM 登录会话，业务 ID 以字符串传输。
 */
@RestController
@RequiredArgsConstructor
@RequestMapping(API_ROOT)
public class SocialController {
    private final SocialReader reader;
    private final SocialWriter writer;
    private final SocialNotices notices;
    private final SocialSync sync;

    public record Feed(String scene, String profileUserId, String cursor, Integer limit) {
    }

    public record Post(String postId) {
    }

    public record Visibility(String postId, String visibility, Integer version) {
    }

    public record Like(String postId, Boolean liked) {
    }

    public record Interaction(String postId, String rootId, String cursor, Integer limit) {
    }

    public record Remove(String commentId) {
    }

    public record Preference(String targetUserId, String kind, Boolean enabled) {
    }

    public record Cursor(String cursor, Integer limit) {
    }

    public record Mark(List<String> noticeIds) {
    }

    private String viewer() {
        return UserContextHolder.getUserId();
    }

    @PostMapping("/feed/list")
    public Page<SocialReader.Card> feed(@RequestBody Feed input) {
        return reader.feed(viewer(), input.scene(), input.profileUserId(), input.cursor(), limit(input.limit()));
    }

    @PostMapping("/post/detail")
    public SocialReader.Card detail(@RequestBody Post input) {
        return reader.detail(viewer(), id(input.postId()));
    }

    @PostMapping("/post/create")
    public SocialWriter.Published publish(@RequestBody SocialWriter.Publish input) {
        return writer.publish(viewer(), input);
    }

    @PostMapping("/post/delete")
    public void delete(@RequestBody Post input) {
        writer.delete(viewer(), id(input.postId()));
    }

    @PostMapping("/post/visibility")
    public void visibility(@RequestBody Visibility input) {
        writer.changeVisibility(viewer(), id(input.postId()), input.visibility(), input.version());
    }

    @PostMapping("/like/set")
    public void like(@RequestBody Like input) {
        writer.like(viewer(), id(input.postId()), input.liked());
    }

    @PostMapping("/like/list")
    public Page<SocialReader.Person> likes(@RequestBody Interaction input) {
        return reader.likes(viewer(), id(input.postId()), input.cursor(), limit(input.limit()));
    }

    @PostMapping("/comment/create")
    public SocialWriter.Commented comment(@RequestBody SocialWriter.Comment input) {
        return writer.comment(viewer(), input);
    }

    @PostMapping("/comment/list")
    public Page<SocialReader.Comment> comments(@RequestBody Interaction input) {
        return reader.comments(viewer(), id(input.postId()), input.rootId(), input.cursor(), limit(input.limit()));
    }

    @PostMapping("/comment/delete")
    public void remove(@RequestBody Remove input) {
        writer.deleteComment(viewer(), id(input.commentId()));
    }

    @PostMapping("/notice/list")
    public Page<SocialNotices.Notice> list(@RequestBody Cursor input) {
        return notices.list(viewer(), input.cursor(), limit(input.limit()));
    }

    @PostMapping("/notice/unread")
    public Map<String, Long> unread() {
        return Map.of(COUNT, notices.unread(viewer()));
    }

    @PostMapping("/notice/read")
    public void read(@RequestBody Mark input) {
        notices.read(viewer(), input.noticeIds());
    }

    @PostMapping("/sync")
    public SocialSync.Snapshot sync(@RequestBody(required = false) SocialSync.Request input) {
        return sync.snapshot(viewer(), input);
    }

    @PostMapping("/preference/set")
    public void preference(@RequestBody Preference input) {
        writer.preference(viewer(), input.targetUserId(), input.kind(), input.enabled());
    }

    @PostMapping("/preference/list")
    public Page<SocialReader.Preference> preferences(@RequestBody Cursor input) {
        return reader.preferences(viewer(), input.cursor(), limit(input.limit()));
    }
}
