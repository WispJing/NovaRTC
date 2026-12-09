package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.controller.GroupController.Request;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** 群管理写操作统一锁定群行，避免权限检查与成员变更并发交错。 */
@Service
@RequiredArgsConstructor
public class GroupManagementService {
    private static final SecureRandom GROUP_NUMBER_RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final UserRelationCacheService caches;
    private final io.github.xiaotang.novartc.server.util.MinioUrlResolver minioUrlResolver;
    private final MessagePersistenceService persistence;

    /** 与群管理写操作共用行锁，在持久化完成后释放；网络分发在事务外进行。 */
    @Transactional(rollbackFor = Exception.class)
    public MessagePersistenceService.PersistResult persistGroupMessage(io.github.xiaotang.novartc.server.proto.ChatMessage.MsgBody message, String user) {
        require(message.hasGroupChatInfo(), "群聊信息无效");
        String group = message.getGroupChatInfo().getGroupId();
        String chat = message.getGroupChatInfo().getChatId();
        require(!jdbc.queryForList("SELECT id FROM im_group_chat WHERE id=? AND chat_id=? AND is_deleted=0 FOR UPDATE", String.class, group, chat).isEmpty(), "群聊不存在");
        String error = validateSend(user, group, chat);
        require(error.isBlank(), error);
        return persistence.persistOnce(message, user);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(String actor, Request r) {
        require(actor != null && !actor.isBlank(), "未登录");
        require(r.getGroupName() != null && !r.getGroupName().isBlank() && r.getGroupName().length() <= 255, "群名称无效");
        String group = id(), chat = id();
        insertGroup(group, chat, r.getGroupName().trim());
        addMember(group, actor, "OWNER");
        Set<String> affected = new LinkedHashSet<>(); affected.add(actor);
        inviteUsers(group, actor, r.getUserIds(), affected);
        refresh(group, affected);
        return Map.of("groupId", group, "chatId", chat);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> detail(String actor, Request r) {
        require(r.getGroupId() != null, "群不存在");
        List<Map<String, Object>> groups = jdbc.query("SELECT id,chat_id,group_name,announcement,mute_all FROM im_group_chat WHERE id=? AND is_deleted=0", (rs, n) -> {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("groupId", rs.getString(1)); v.put("chatId", rs.getString(2)); v.put("groupName", rs.getString(3));
            v.put("announcement", rs.getString(4)); v.put("muteAll", rs.getBoolean(5)); return v;
        }, r.getGroupId());
        require(!groups.isEmpty(), "群不存在");
        String role = role(r.getGroupId(), actor);
        Map<String, Object> result = groups.get(0); result.put("role", role);
        result.put("members", jdbc.query("SELECT m.user_id,m.member_role,m.mute_until,u.username,u.avatar_url,u.user_num FROM im_group_member m LEFT JOIN im_user u ON u.id=m.user_id AND u.is_deleted=0 WHERE m.group_id=? AND m.is_deleted=0 ORDER BY m.joined_at,m.id", (rs, n) -> {
            Map<String, Object> m = new LinkedHashMap<>(); m.put("userId", rs.getString(1)); m.put("role", rs.getString(2));
            LocalDateTime until = rs.getObject(3, LocalDateTime.class); m.put("muteUntil", until == null ? null : until.toInstant(ZoneOffset.UTC).toString());
            m.put("username", rs.getString(4)); m.put("avatarUrl", minioUrlResolver.resolve(rs.getString(5)));
            m.put("userNum", rs.getString(6)); return m;
        }, r.getGroupId()));
        return result;
    }

    @Transactional(rollbackFor = Exception.class)
    public void change(String actor, Request r, String operation) {
        String group = r.getGroupId();
        require(group != null && !group.isBlank(), "群不存在");
        require(!jdbc.queryForList("SELECT id FROM im_group_chat WHERE id=? AND is_deleted=0 FOR UPDATE", String.class, group).isEmpty(), "群不存在");
        String ownRole = role(group, actor);
        Set<String> affected = new LinkedHashSet<>();
        switch (operation) {
            case "invite" -> { manager(ownRole); inviteUsers(group, actor, r.getUserIds(), affected); }
            case "remove" -> {
                manager(ownRole); String targetRole = role(group, r.getUserId());
                require(!actor.equals(r.getUserId()) && ("OWNER".equals(ownRole) ? !"OWNER".equals(targetRole) : "MEMBER".equals(targetRole)), "无权移除该成员");
                removeMember(group, r.getUserId()); affected.add(r.getUserId());
            }
            case "announcement" -> {
                manager(ownRole); require(r.getAnnouncement() == null || r.getAnnouncement().length() <= 5000, "公告过长");
                jdbc.update("UPDATE im_group_chat SET announcement=? WHERE id=?", r.getAnnouncement(), group);
            }
            case "mute-all" -> { manager(ownRole); require(r.getMuteAll() != null, "禁言状态不能为空"); jdbc.update("UPDATE im_group_chat SET mute_all=? WHERE id=?", r.getMuteAll(), group); }
            case "mute" -> {
                manager(ownRole); String targetRole = role(group, r.getUserId());
                require(!actor.equals(r.getUserId()) && ("OWNER".equals(ownRole) ? !"OWNER".equals(targetRole) : "MEMBER".equals(targetRole)), "无权禁言该成员");
                String until = null;
                if (r.getMuteUntil() != null) {
                    try { Instant instant = Instant.parse(r.getMuteUntil()); require(instant.isAfter(Instant.now()), "禁言时间必须晚于当前时间"); until = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC).format(instant); }
                    catch (java.time.DateTimeException e) { throw new ApplicationException("禁言时间须为 UTC 时间"); }
                }
                jdbc.update("UPDATE im_group_member SET mute_until=? WHERE group_id=? AND user_id=? AND is_deleted=0", until, group, r.getUserId());
            }
            case "role" -> {
                owner(ownRole); require("ADMIN".equals(r.getRole()) || "MEMBER".equals(r.getRole()), "角色无效");
                require(!"OWNER".equals(role(group, r.getUserId())), "不能修改群主角色");
                jdbc.update("UPDATE im_group_member SET member_role=? WHERE group_id=? AND user_id=? AND is_deleted=0", r.getRole(), group, r.getUserId());
            }
            case "transfer" -> {
                owner(ownRole); require(!actor.equals(r.getUserId()), "不能转让给自己"); role(group, r.getUserId());
                jdbc.update("UPDATE im_group_member SET member_role='MEMBER' WHERE group_id=? AND user_id=? AND is_deleted=0", group, actor);
                jdbc.update("UPDATE im_group_member SET member_role='OWNER',mute_until=NULL WHERE group_id=? AND user_id=? AND is_deleted=0", group, r.getUserId());
            }
            case "leave" -> { require(!"OWNER".equals(ownRole), "群主须先转让或解散群聊"); removeMember(group, actor); affected.add(actor); }
            case "dissolve" -> {
                owner(ownRole); affected.addAll(jdbc.queryForList("SELECT user_id FROM im_group_member WHERE group_id=? AND is_deleted=0", String.class, group));
                jdbc.update("UPDATE im_group_chat SET is_deleted=1 WHERE id=?", group);
                jdbc.update("UPDATE im_group_member SET is_deleted=1 WHERE group_id=? AND is_deleted=0", group);
            }
            default -> throw new ApplicationException("未知操作");
        }
        if (!affected.isEmpty()) refresh(group, affected);
    }

    /** 实时校验数据库，独立于风控禁言和异步关系缓存。 */
    public String validateSend(String user, String group, String chat) {
        List<String> errors = jdbc.query("SELECT m.member_role, g.mute_all, (m.mute_until IS NOT NULL AND m.mute_until > UTC_TIMESTAMP()) FROM im_group_chat g JOIN im_group_member m ON m.group_id=g.id AND m.is_deleted=0 WHERE g.id=? AND g.chat_id=? AND g.is_deleted=0 AND m.user_id=?", (rs, n) -> {
            if (rs.getBoolean(3)) return "你已被该群禁言";
            if (rs.getBoolean(2) && "MEMBER".equals(rs.getString(1))) return "当前群已开启全员禁言";
            return "";
        }, group, chat, user);
        return errors.isEmpty() ? "无权访问该群聊" : errors.get(0);
    }

    public Set<String> activeMembers(String group, String chat) {
        return new LinkedHashSet<>(jdbc.queryForList("SELECT m.user_id FROM im_group_member m JOIN im_group_chat g ON g.id=m.group_id AND g.is_deleted=0 WHERE m.group_id=? AND g.chat_id=? AND m.is_deleted=0", String.class, group, chat));
    }

    private void inviteUsers(String group, String actor, List<String> ids, Set<String> affected) {
        if (ids == null) return;
        require(ids.size() <= 200, "邀请人数过多");
        for (String user : new LinkedHashSet<>(ids)) {
            require(user != null && !user.isBlank(), "用户无效");
            if (actor.equals(user)) continue;
            require(!jdbc.queryForList("SELECT id FROM im_user WHERE id=? AND is_deleted=0", String.class, user).isEmpty(), "用户不存在");
            List<Integer> active = jdbc.queryForList("SELECT is_deleted FROM im_group_member WHERE group_id=? AND user_id=?", Integer.class, group, user);
            if (active.isEmpty()) addMember(group, user, "MEMBER");
            else if (active.get(0) != 0) jdbc.update("UPDATE im_group_member SET is_deleted=0,member_role='MEMBER',mute_until=NULL,joined_at=UTC_TIMESTAMP() WHERE group_id=? AND user_id=?", group, user);
            else continue;
            affected.add(user);
        }
    }
    private void addMember(String group, String user, String role) { jdbc.update("INSERT INTO im_group_member(id,group_id,user_id,joined_at,member_role) VALUES(?,?,?,UTC_TIMESTAMP(),?)", id(), group, user, role); }
    private void removeMember(String group, String user) { jdbc.update("UPDATE im_group_member SET is_deleted=1,mute_until=NULL WHERE group_id=? AND user_id=? AND is_deleted=0", group, user); }
    private String role(String group, String user) {
        require(user != null && !user.isBlank(), "用户无效");
        List<String> roles = jdbc.queryForList("SELECT member_role FROM im_group_member WHERE group_id=? AND user_id=? AND is_deleted=0", String.class, group, user);
        require(!roles.isEmpty(), "不是群成员"); return roles.get(0);
    }
    private void refresh(String group, Set<String> users) { caches.rebuildUserRelationsCachesAfterCommit(users); caches.rebuildGroupMembersCachesAfterCommit(List.of(group)); }
    private void insertGroup(String group, String chat, String name) {
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                jdbc.update("INSERT INTO im_group_chat(id,chat_id,group_num,group_name) VALUES(?,?,?,?)", group, chat, randomGroupNumber(), name);
                return;
            } catch (DuplicateKeyException e) {
                // 仅群号冲突时重试；群 ID 或会话 ID 冲突不能被掩盖。
                String message = e.getMostSpecificCause().getMessage();
                if (message == null || !message.contains("uk_group_num")) throw e;
            }
        }
        throw new ApplicationException("群号分配失败，请重试");
    }

    static String randomGroupNumber() {
        StringBuilder number = new StringBuilder(10);
        for (int i = 0; i < 10; i++) number.append(GROUP_NUMBER_RANDOM.nextInt(9) + 1);
        return number.toString();
    }

    private static void owner(String role) { require("OWNER".equals(role), "仅群主可操作"); }
    private static void manager(String role) { require("OWNER".equals(role) || "ADMIN".equals(role), "仅群主或管理员可操作"); }
    private static void require(boolean ok, String error) { if (!ok) throw new ApplicationException(error); }
    private static String id() { return UUID.randomUUID().toString().replace("-", ""); }
}
