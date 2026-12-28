package io.github.xiaotang.novartc.server.service;

import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaotang.novartc.server.entity.mysql.ImFriend;

/**
 * 好友关系服务，提供好友关系的基础数据操作能力。
 */
public interface IImFriendService extends IService<ImFriend> {
    /** 好友申请通过后建立或恢复双向关系。 */
    void establishPair(String first, String second, String requestId);

    /** 解除登录用户与目标用户之间的双向关系。 */
    void removePair(String owner, String target);
}
