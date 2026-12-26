package io.github.xiaotang.novartc.server.service;

import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;

import java.util.Map;
import java.util.Set;

/**
 * 用户服务，负责用户信息查询与基础数据操作。
 */
public interface IImUserService extends IService<ImUser> {
    /**
     * 按用户主键查询用户信息。
     */
    ImUser selectByUserId(String userId);

    /**
     * 按 ID 批量查询未删除用户的展示资料（ID、编号、昵称、头像）。
     */
    Map<String, ImUser> getActiveUserMap(Set<String> userIds);

    /**
     * 按用户编号查询用户信息。
     */
    ImUser selectByUserNum(String userNum);

    /**
     * 按邮箱查询用户信息。
     */
    ImUser selectByEmail(String email);
}
