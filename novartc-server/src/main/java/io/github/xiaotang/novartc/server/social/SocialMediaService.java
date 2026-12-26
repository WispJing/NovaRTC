package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.ibatis.session.SqlSession;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.xiaotang.novartc.server.social.SocialPolicy.unavailable;
import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.REFRESH;

/** 私有媒体的上传、绑定与授权。MinIO 传输不占用数据库事务或行锁。 */
@Service
@RequiredArgsConstructor
public class SocialMediaService {
    public record Upload(String mediaId, int width, int height) {}
    public record Cover(String mediaId) {}

    private final SqlSession db;
    private final TransactionTemplate transactions;
    private final SocialImageCodec codec;
    private final SocialMediaStorage storage;
    private final SocialPolicy policy;
    private final SocialEvents events;

    /** 先持久化对象键，进程中断、单边成功或数据库更新失败时由回收任务兜底。 */
    public Upload upload(String userId, MultipartFile file) {
        policy.requireWriter(userId);
        var image = codec.normalize(file);
        String prefix = StringUtils.remove(UUID.randomUUID().toString(), '-');
        String original = prefix + ORIGINAL_PATH;
        String thumb = prefix + THUMB_PATH;
        Long id = transactions.execute(status -> {
            lockOwner(userId);
            long pending = db.selectOne(COUNT_PENDING, Map.of(OWNER, userId));
            if (pending >= MAX_PENDING_IMAGES) throw new ApplicationException(PENDING_LIMIT);
            // 自增 ID 经 MyBatis 回填到当前命令的可写参数，不能使用不可变 Map。
            Map<String, Object> params = new HashMap<>();
            params.put(OWNER, userId);
            params.put(OBJECT_KEY, original);
            params.put(THUMB_KEY, thumb);
            params.put(WIDTH, image.width());
            params.put(HEIGHT, image.height());
            params.put(BYTES, image.original().length);
            if (db.insert(REGISTER, params) != 1 || !(params.get(ID) instanceof Number key)) {
                throw new ApplicationException(STORAGE_ERROR);
            }
            return key.longValue();
        });
        storage.save(original, thumb, image);
        if (db.update(FINISH_UPLOAD, Map.of(ID, id)) != 1) {
            throw new ApplicationException(IMAGE_EXPIRED);
        }
        return new Upload(String.valueOf(id), image.width(), image.height());
    }

    /** 以稳定顺序锁定，绑定失败随发帖事务整体回滚。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(String userId, long postId, List<String> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) return;
        if (mediaIds.size() > MAX_POST_IMAGES) throw new ApplicationException(IMAGE_LIMIT);
        List<Long> ids = mediaIds.stream().map(this::parseId).toList();
        if (ids.stream().distinct().count() != ids.size()) throw new ApplicationException(IMAGE_DUPLICATE);
        for (Long id : ids.stream().sorted().toList()) {
            claim(userId, id, BOUND, postId, ids.indexOf(id));
        }
    }

    private void claim(String owner, long id, String state, Long postId, Integer position) {
        Map<String, Object> params = new HashMap<>();
        params.put(STATE, state);
        params.put(POST_ID, postId);
        params.put(POSITION, position);
        params.put(ID, id);
        params.put(OWNER, owner);
        if (db.update(CLAIM, params) != 1) throw new ApplicationException(IMAGE_UNAVAILABLE);
    }

    private long parseId(String id) {
        try {
            long value = Long.parseLong(id);
            if (value > 0) return value;
        } catch (NumberFormatException ignored) {
            // 空值、溢出和非法格式统一处理。
        }
        throw unavailable();
    }

    private void lockOwner(String ownerId) {
        if (db.selectOne(LOCK_OWNER, Map.of(OWNER, ownerId)) == null) throw unavailable();
    }

    /** 同一用户的并发替换串行执行；旧封面立即不可访问，异步清理。 */
    @Transactional
    public Cover setCover(String userId, String mediaId) {
        policy.requireWriter(userId);
        long id = parseId(mediaId);
        lockOwner(userId);
        Long previous = db.selectOne(LOCK_COVER, Map.of(OWNER, userId));
        if (previous != null && previous == id) return new Cover(String.valueOf(id));
        claim(userId, id, COVER, null, null);
        if (previous != null) {
            db.update(RETIRE_COVER, Map.of(ID, previous, OWNER, userId));
            db.update(CHANGE_COVER, Map.of(ID, id, OWNER, userId));
        } else {
            db.insert(CREATE_COVER, Map.of(ID, id, OWNER, userId));
        }
        events.send(userId, REFRESH, null);
        return new Cover(String.valueOf(id));
    }

    public Cover cover(String viewer, String target) {
        policy.requireAccess(viewer);
        String owner = target == null || target.isBlank() ? viewer : target;
        if (!policy.canSeeProfile(viewer, owner)) throw unavailable();
        return new Cover(db.selectOne(READ_COVER, Map.of(OWNER, owner)));
    }

    /** 原图、缩略图共用当前鉴权；未绑定对象仅上传者本人可读。 */
    public void stream(String viewer, String mediaId, String variant, HttpServletResponse response) throws IOException {
        policy.requireAccess(viewer);
        long id = parseId(mediaId);
        Map<String, Object> media = db.selectOne(READ_MEDIA, Map.of(ID, id));
        if (media == null) throw unavailable();
        String owner = (String) media.get(OWNER);
        switch ((String) media.get(STATE)) {
            case BOUND -> policy.requireReadable(viewer, ((Number) media.get(POST_ID)).longValue());
            case COVER -> {
                if (!String.valueOf(id).equals(cover(viewer, owner).mediaId())) throw unavailable();
            }
            case READY -> {
                if (!viewer.equals(owner)) throw unavailable();
            }
            default -> throw unavailable();
        }
        String key = switch (variant) {
            case THUMB -> THUMB_KEY;
            case ORIGINAL -> OBJECT_KEY;
            default -> throw unavailable();
        };
        storage.stream((String) media.get(key), response);
    }

    /** 仅在后台已完成审核工单授权后调用；再次核对媒体确属该工单原帖。 */
    public void streamEvidence(long postId, long mediaId, HttpServletResponse response) throws IOException {
        String key = db.selectOne(READ_EVIDENCE, Map.of(POST_ID, postId, ID, mediaId));
        if (key == null) throw unavailable();
        storage.stream(key, response);
    }
}
