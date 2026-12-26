package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.mapper.SocialMediaMapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;

import static io.github.xiaotang.novartc.server.social.SocialPolicy.unavailable;
import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.REFRESH;

/**
 * 私有媒体的上传、绑定与授权。MinIO 传输不占用数据库事务或行锁。
 */
@Service
@RequiredArgsConstructor
public class SocialMediaService {
    public record Upload(String mediaId, int width, int height) {
    }

    public record Cover(String mediaId) {
    }

    private final SocialMediaMapper mediaMapper;
    private final TransactionTemplate transactions;
    private final SocialImageCodec codec;
    private final SocialMediaStorage storage;
    private final SocialPolicy policy;
    private final SocialEvents events;

    /**
     * 先持久化对象键，进程中断、单边成功或数据库更新失败时由回收任务兜底。
     */
    public Upload upload(String userId, MultipartFile file) {
        policy.requireWriter(userId);
        var image = codec.normalize(file);
        String prefix = StringUtil.uuid32();
        String original = prefix + ORIGINAL_PATH;
        String thumb = prefix + THUMB_PATH;
        String id = StringUtil.uuid32();
        transactions.executeWithoutResult(status -> {
            lockOwner(userId);
            long pending = mediaMapper.countPending(userId);
            if (pending >= MAX_PENDING_IMAGES) throw new ApplicationException(PENDING_LIMIT);
            var registration = new SocialMediaMapper.Registration(id, userId, original, thumb,
                    image.width(), image.height(), image.original().length);
            if (mediaMapper.register(registration) != 1) {
                throw new ApplicationException(STORAGE_ERROR);
            }
        });
        storage.save(original, thumb, image);
        if (mediaMapper.finishUpload(id) != 1) {
            throw new ApplicationException(IMAGE_EXPIRED);
        }
        return new Upload(id, image.width(), image.height());
    }

    /**
     * 以稳定顺序锁定，绑定失败随发帖事务整体回滚。
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(String userId, String postId, List<String> mediaIds) {
        if (mediaIds == null || mediaIds.isEmpty()) return;
        if (mediaIds.size() > MAX_POST_IMAGES) throw new ApplicationException(IMAGE_LIMIT);
        List<String> ids = mediaIds.stream().map(SocialPage::id).toList();
        if (ids.stream().distinct().count() != ids.size()) throw new ApplicationException(IMAGE_DUPLICATE);
        for (String id : ids.stream().sorted().toList()) {
            claim(userId, id, BOUND, postId, ids.indexOf(id));
        }
    }

    private void claim(String owner, String id, String state, String postId, Integer position) {
        if (mediaMapper.claim(owner, id, state, postId, position) != 1)
            throw new ApplicationException(IMAGE_UNAVAILABLE);
    }

    private void lockOwner(String ownerId) {
        if (mediaMapper.lockOwner(ownerId) == null) throw unavailable();
    }

    /**
     * 同一用户的并发替换串行执行；旧封面立即不可访问，异步清理。
     */
    @Transactional
    public Cover setCover(String userId, String mediaId) {
        policy.requireWriter(userId);
        String id = SocialPage.id(mediaId);
        lockOwner(userId);
        String previous = mediaMapper.lockCover(userId);
        if (id.equals(previous)) return new Cover(id);
        claim(userId, id, COVER, null, null);
        if (previous != null) {
            mediaMapper.retireCover(userId, previous);
            mediaMapper.changeCover(userId, id);
        } else {
            mediaMapper.createCover(userId, id);
        }
        events.send(userId, REFRESH, null);
        return new Cover(id);
    }

    public Cover cover(String viewer, String target) {
        policy.requireAccess(viewer);
        String owner = target == null || target.isBlank() ? viewer : target;
        if (!policy.canSeeProfile(viewer, owner)) throw unavailable();
        return new Cover(mediaMapper.readCover(owner));
    }

    /**
     * 原图、缩略图共用当前鉴权；未绑定对象仅上传者本人可读。
     */
    public void stream(String viewer, String mediaId, String variant, HttpServletResponse response) throws IOException {
        policy.requireAccess(viewer);
        String id = SocialPage.id(mediaId);
        var media = mediaMapper.readMedia(id);
        if (media == null) throw unavailable();
        String owner = media.ownerId();
        switch (media.state()) {
            case BOUND -> policy.requireReadable(viewer, media.postId());
            case COVER -> {
                if (!id.equals(cover(viewer, owner).mediaId())) throw unavailable();
            }
            case READY -> {
                if (!viewer.equals(owner)) throw unavailable();
            }
            default -> throw unavailable();
        }
        String key = switch (variant) {
            case THUMB -> media.thumbKey();
            case ORIGINAL -> media.objectKey();
            default -> throw unavailable();
        };
        storage.stream(key, response);
    }

    /**
     * 仅在后台已完成审核工单授权后调用；再次核对媒体确属该工单原帖。
     */
    public void streamEvidence(String postId, String mediaId, HttpServletResponse response) throws IOException {
        String key = mediaMapper.readEvidence(postId, mediaId);
        if (key == null) throw unavailable();
        storage.stream(key, response);
    }
}
