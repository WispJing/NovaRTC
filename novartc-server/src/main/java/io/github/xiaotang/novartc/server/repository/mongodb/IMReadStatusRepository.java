package io.github.xiaotang.novartc.server.repository.mongodb;

import io.github.xiaotang.novartc.server.entity.mongodb.IMReadStatus;

import java.util.List;
import java.util.Set;

/**
 * Created on 2026/3/24 12:00
 *
 * @author tangj
 * @description
 */
public interface IMReadStatusRepository extends BaseMongoDao<IMReadStatus> {
    Set<String> findReadMessageIds(String userId, List<String> messageIds);

    /**
     * 返回本次写入实际新增的已读消息 ID，不含并发请求已写入的记录。
     */
    List<String> upsertReadStatuses(String userId, List<String> messageIds);
}
