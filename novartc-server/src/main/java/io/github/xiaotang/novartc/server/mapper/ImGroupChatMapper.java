package io.github.xiaotang.novartc.server.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 群聊 Mapper，负责群聊信息表的数据访问。
 */
public interface ImGroupChatMapper extends BaseMapper<ImGroupChat> {
    /**
     * 查询指定用户参与的群聊列表。
     */
    List<ImGroupChat> selectGroupChatsByUserId(@Param("userId") String userId);

    @Select("SELECT id FROM im_group_chat WHERE id=#{groupId} AND is_deleted=0 FOR UPDATE")
    String lockGroup(@Param("groupId") String groupId);

    @Select("SELECT id FROM im_group_chat WHERE id=#{groupId} AND chat_id=#{chatId} AND is_deleted=0 FOR UPDATE")
    String lockGroupChat(@Param("groupId") String groupId, @Param("chatId") String chatId);

    record GroupDetail(String groupId, String chatId, String groupName, String announcement, boolean muteAll) {
    }

    @Select("""
            SELECT id AS groupId, chat_id AS chatId, group_name AS groupName, announcement, mute_all AS muteAll
            FROM im_group_chat WHERE id=#{groupId} AND is_deleted=0
            """)
    GroupDetail selectDetail(@Param("groupId") String groupId);

    record GroupSnapshot(String chatId, String name, String groupNum, boolean muteAll, boolean deleted) {
    }

    /**
     * 解散后仍需原会话 ID 向成员推送移除事件。
     */
    @Select("""
            SELECT chat_id AS chatId, group_name AS name, group_num AS groupNum, mute_all AS muteAll, is_deleted AS deleted
            FROM im_group_chat WHERE id=#{groupId}
            """)
    GroupSnapshot selectSnapshotIncludingDeleted(@Param("groupId") String groupId);

    @Update("UPDATE im_group_chat SET announcement=#{announcement} WHERE id=#{groupId} AND is_deleted=0")
    int updateAnnouncement(@Param("groupId") String groupId, @Param("announcement") String announcement);

    @Update("UPDATE im_group_chat SET mute_all=#{muteAll} WHERE id=#{groupId} AND is_deleted=0")
    int updateMuteAll(@Param("groupId") String groupId, @Param("muteAll") boolean muteAll);
}
