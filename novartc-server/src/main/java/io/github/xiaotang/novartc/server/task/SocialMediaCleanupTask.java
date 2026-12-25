package io.github.xiaotang.novartc.server.task;

import io.github.xiaotang.novartc.common.job.JobHandler;
import io.github.xiaotang.novartc.server.social.SocialMediaStorage;
import lombok.RequiredArgsConstructor;
import org.apache.ibatis.session.SqlSession;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

import static io.github.xiaotang.novartc.server.social.constants.SocialMediaConstants.*;

/** 先原子变更状态再删除对象。中断时保留 PURGING 记录，下一轮重试。 */
@Component
@RequiredArgsConstructor
public class SocialMediaCleanupTask {
    private final SqlSession db;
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
            db.update(MARK_EXPIRED);
            if (retentionDays > 0) {
                db.update(MARK_DELETED, Map.of(RETENTION_DAYS, retentionDays));
            }
            List<Map<String, Object>> batch = db.selectList(PURGE_BATCH);
            for (var row : batch) {
                storage.remove((String) row.get(OBJECT_KEY));
                storage.remove((String) row.get(THUMB_KEY));
                db.delete(DELETE_PURGED, Map.of(ID, row.get(ID)));
            }
        } finally {
            if (lock.isHeldByCurrentThread()) lock.unlock();
        }
    }
}
