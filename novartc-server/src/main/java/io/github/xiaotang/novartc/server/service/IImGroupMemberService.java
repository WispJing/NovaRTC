package io.github.xiaotang.novartc.server.service;

import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import io.github.xiaotang.novartc.server.mapper.ImGroupMemberMapper;

import java.util.List;

/**
 * 群成员服务，提供群成员关系的基础数据操作能力。
 */
public interface IImGroupMemberService extends IService<ImGroupMember> {
    List<ImGroupMemberMapper.SpeakingState> speakingStates(String userId);
}
