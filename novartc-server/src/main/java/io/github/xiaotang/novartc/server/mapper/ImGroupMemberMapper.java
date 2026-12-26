package io.github.xiaotang.novartc.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 群成员 Mapper，负责群成员关系表的数据访问。
 */
public interface ImGroupMemberMapper extends BaseMapper<ImGroupMember> {
    record SpeakingState(String groupId, String role, boolean muteAll, LocalDateTime muteUntil) {
    }

    @Select("""
            SELECT m.group_id AS groupId, m.member_role AS `role`, g.mute_all AS muteAll, m.mute_until AS muteUntil
            FROM im_group_member m JOIN im_group_chat g ON g.id=m.group_id
            WHERE m.user_id=#{userId} AND m.is_deleted=0 AND g.is_deleted=0
            """)
    List<SpeakingState> speakingStates(@Param("userId") String userId);

    record SendPermission(String role, boolean muteAll, boolean muted) {
    }

    @Select("""
            SELECT m.member_role AS `role`, g.mute_all AS muteAll,
                   (m.mute_until IS NOT NULL AND m.mute_until > UTC_TIMESTAMP()) AS muted
            FROM im_group_chat g JOIN im_group_member m ON m.group_id=g.id
            WHERE g.id=#{groupId} AND g.chat_id=#{chatId} AND m.user_id=#{userId}
              AND g.is_deleted=0 AND m.is_deleted=0
            """)
    SendPermission selectSendPermission(@Param("groupId") String groupId, @Param("chatId") String chatId,
                                        @Param("userId") String userId);

    @Select("SELECT member_role FROM im_group_member WHERE group_id=#{groupId} AND user_id=#{userId} AND is_deleted=0")
    String selectActiveRole(@Param("groupId") String groupId, @Param("userId") String userId);

    @Select("""
            SELECT EXISTS(SELECT 1 FROM im_group_member m JOIN im_group_chat g ON g.id=m.group_id
                          WHERE g.chat_id=#{chatId} AND m.user_id=#{userId} AND g.is_deleted=0 AND m.is_deleted=0
                            AND m.member_role IN ('OWNER','ADMIN'))
            """)
    boolean isChatManager(@Param("chatId") String chatId, @Param("userId") String userId);

    @Select("""
            SELECT m.user_id FROM im_group_member m JOIN im_group_chat g ON g.id=m.group_id
            WHERE m.group_id=#{groupId} AND g.chat_id=#{chatId} AND g.is_deleted=0 AND m.is_deleted=0
            """)
    List<String> selectActiveChatMemberIds(@Param("groupId") String groupId, @Param("chatId") String chatId);

    record MemberDetail(String userId, String role, LocalDateTime muteUntil, String username, String avatarUrl,
                        String userNum) {
    }

    @Select("""
            SELECT m.user_id AS userId, m.member_role AS `role`, m.mute_until AS muteUntil,
                   u.username, u.avatar_url AS avatarUrl, u.user_num AS userNum
            FROM im_group_member m LEFT JOIN im_user u ON u.id=m.user_id AND u.is_deleted=0
            WHERE m.group_id=#{groupId} AND m.is_deleted=0 ORDER BY m.joined_at,m.id
            """)
    List<MemberDetail> selectMemberDetails(@Param("groupId") String groupId);

    record MemberSnapshot(String userId, String role, LocalDateTime muteUntil) {
    }

    @Select("""
            SELECT user_id AS userId, member_role AS `role`, mute_until AS muteUntil
            FROM im_group_member WHERE group_id=#{groupId} AND is_deleted=0
            """)
    List<MemberSnapshot> selectMemberSnapshots(@Param("groupId") String groupId);

    /**
     * null 表示从未加入；已退出成员复用原记录，避免违反群成员唯一键。
     */
    @Select("SELECT is_deleted FROM im_group_member WHERE group_id=#{groupId} AND user_id=#{userId}")
    Boolean selectDeletionState(@Param("groupId") String groupId, @Param("userId") String userId);

    @Insert("""
            INSERT INTO im_group_member(id,group_id,user_id,joined_at,member_role)
            VALUES(#{id},#{groupId},#{userId},UTC_TIMESTAMP(),#{role})
            """)
    int insertMember(@Param("id") String id, @Param("groupId") String groupId,
                     @Param("userId") String userId, @Param("role") String role);

    @Update("""
            UPDATE im_group_member SET is_deleted=0,member_role='MEMBER',mute_until=NULL,joined_at=UTC_TIMESTAMP()
            WHERE group_id=#{groupId} AND user_id=#{userId} AND is_deleted=1
            """)
    int restoreMember(@Param("groupId") String groupId, @Param("userId") String userId);

    @Update("""
            UPDATE im_group_member SET is_deleted=1,mute_until=NULL
            WHERE group_id=#{groupId} AND user_id=#{userId} AND is_deleted=0
            """)
    int removeMember(@Param("groupId") String groupId, @Param("userId") String userId);

    @Update("""
            UPDATE im_group_member SET mute_until=#{until}
            WHERE group_id=#{groupId} AND user_id=#{userId} AND is_deleted=0
            """)
    int updateMuteUntil(@Param("groupId") String groupId, @Param("userId") String userId,
                        @Param("until") LocalDateTime until);

    @Update("""
            UPDATE im_group_member SET member_role=#{role}
            WHERE group_id=#{groupId} AND user_id=#{userId} AND is_deleted=0
            """)
    int updateRole(@Param("groupId") String groupId, @Param("userId") String userId, @Param("role") String role);

    @Update("""
            UPDATE im_group_member SET member_role='OWNER',mute_until=NULL
            WHERE group_id=#{groupId} AND user_id=#{userId} AND is_deleted=0
            """)
    int promoteOwner(@Param("groupId") String groupId, @Param("userId") String userId);
}
