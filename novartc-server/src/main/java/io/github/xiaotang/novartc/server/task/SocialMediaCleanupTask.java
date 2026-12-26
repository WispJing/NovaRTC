package io.github.xiaotang.novartc.server.task;

import io.github.xiaotang.novartc.common.job.JobHandler;
import io.github.xiaotang.novartc.server.mapper.SocialMediaMapper;
import io.github.xiaotang.novartc.server.social.SocialMediaStorage;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;

/**
 * 先原子变更状态再删除对象。中断时保留 PURGING 记录，下一轮重试。
 */
@Component
@RequiredArgsConstructor
public class SocialMediaCleanupTask {
    private final SocialMediaMapper mediaMapper;
    private final RedissonClient redisson;
    private final SocialMediaStorage storage;

    // 未配置经审批的保留期时，不物理删除任何已发布过的动态图片。
    @Value(RETENTION_CONFIG)
    private int retentionDays;

    @JobHandler(jobName = CLEANUP_NAME, remark = CLEANUP_REMARK)
    public void execute() {
        var lock = redisson.getLock(CLEANUP_LOCK);
        if (!lock.tryLock()) return;
        try {
            // 与发布/设置封面的条件更新互斥，发布成功的图片不会因候选查询过时而被误删。
            mediaMapper.markExpired();
            if (retentionDays > 0) {
                mediaMapper.markDeleted(retentionDays);
            }
            for (var row : mediaMapper.purgeBatch()) {
                storage.remove(row.objectKey());
                storage.remove(row.thumbKey());
                mediaMapper.deletePurged(row.id());
            }
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }
}
