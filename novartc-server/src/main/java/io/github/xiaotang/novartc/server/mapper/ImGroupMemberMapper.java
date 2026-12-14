package io.github.xiaotang.novartc.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 群成员 Mapper，负责群成员关系表的数据访问。
 */
public interface ImGroupMemberMapper extends BaseMapper<ImGroupMember> {
    record SpeakingState(String groupId, String role, boolean muteAll, LocalDateTime muteUntil) {}

    @Select("""
            SELECT m.group_id AS groupId, m.member_role AS `role`, g.mute_all AS muteAll, m.mute_until AS muteUntil
            FROM im_group_member m JOIN im_group_chat g ON g.id=m.group_id
            WHERE m.user_id=#{userId} AND m.is_deleted=0 AND g.is_deleted=0
            """)
    List<SpeakingState> speakingStates(@Param("userId") String userId);
}
