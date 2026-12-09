package io.github.xiaotang.novartc.server.hermes.control;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaotang.novartc.common.exception.BusinessException;
import io.github.xiaotang.novartc.common.result.ResultCode;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties.GroupPolicy;
import io.github.xiaotang.novartc.server.mapper.ImGroupChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImGroupMemberMapper;
import io.github.xiaotang.novartc.server.mapper.ImUserMapper;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.UUID;

/**
 * 群默认配置是授权上界；Mongo 按群只收窄功能开关，不能扩大服务器授权。
 * 控制/隐私读取故障直接抛出，调用方必须停止 AI/记忆，不能回退初始同意。
 * 两个集合均以作用域复合 _id 唯一定位；不设置 TTL，尤其 opt-out 不得自动过期。
 */
@Service
@RequiredArgsConstructor
public class HermesAccessService {
    private static final String CONTROL = "hermes_control";
    private static final String PRIVACY = "hermes_privacy";
    private final HermesProperties properties;
    private final ImGroupChatMapper groups;
    private final ImGroupMemberMapper members;
    private final ImUserMapper users;
    private final MongoTemplate mongo;
    private final JdbcTemplate jdbc;

    /** 运行时有效策略；停用、未授权、群不存在均返回 null。 */
    public GroupPolicy policy(String chatId) {
        if (!properties.isEnabled()) return null;
        GroupPolicy configured = properties.getDefaultGroup();
        if (configured == null || !configured.isEnabled() || groupId(chatId) == null) return null;
        GroupPolicy result = merged(chatId, configured);
        return result.isEnabled() ? result : null;
    }

    /** 群记录主键不是聊天会话 ID；所有成员查询都使用此前查得的主键。 */
    public String groupId(String chatId) {
        ImGroupChat group = group(chatId);
        return group == null ? null : group.getId();
    }

    public boolean member(String chatId, String userId) {
        if (userId == null || userId.isBlank()) return false;
        String groupId = groupId(chatId);
        return groupId != null && members.selectCount(new LambdaQueryWrapper<ImGroupMember>()
                .eq(ImGroupMember::getGroupId, groupId)
                .eq(ImGroupMember::getUserId, userId)
                .eq(ImGroupMember::getIsDeleted, false)) > 0;
    }

    /** 仅供单次连续校验使用；不得跨发送前后 fence 或其他安全边界复用。 */
    public MembershipCheck membershipCheck(String chatId) {
        return new MembershipCheck(chatId);
    }

    public final class MembershipCheck {
        private final String chatId;
        private final java.util.Map<String, Boolean> checked = new java.util.HashMap<>();
        private boolean groupLoaded;
        private String groupId;

        private MembershipCheck(String chatId) {
            this.chatId = chatId;
        }

        public boolean member(String userId) {
            if (userId == null || userId.isBlank()) return false;
            return checked.computeIfAbsent(userId, id -> {
                if (!groupLoaded) {
                    groupId = HermesAccessService.this.groupId(chatId);
                    groupLoaded = true;
                }
                return groupId != null && members.selectCount(new LambdaQueryWrapper<ImGroupMember>()
                        .eq(ImGroupMember::getGroupId, groupId)
                        .eq(ImGroupMember::getUserId, id)
                        .eq(ImGroupMember::getIsDeleted, false)) > 0;
            });
        }
    }

    public void requireMember(String chatId, String userId) {
        if (!member(chatId, userId)) throw new BusinessException(ResultCode.FORBIDDEN);
    }

    /** 平台管理员可以非群成员；配置委托管理员必须仍是有效群成员。 */
    public void requireManager(String chatId, String userId) {
        requireGroup(chatId);
        if (userId == null || userId.isBlank()) throw new BusinessException(ResultCode.UNAUTHORIZED);
        ImUser user = users.selectById(userId);
        if (user == null || !Boolean.FALSE.equals(user.getIsDeleted())) throw new BusinessException(ResultCode.FORBIDDEN);
        if (Boolean.TRUE.equals(user.getIsAdmin())) return;
        GroupPolicy configured = properties.getDefaultGroup();
        if (configured == null || configured.getManagerIds() == null || !configured.getManagerIds().contains(userId)) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        requireMember(chatId, userId);
    }

    /** 群主和群管理员仅可修改总开关；其他字段仍需原有管理权限。 */
    public void requirePolicyManager(String chatId, String userId, GroupUpdate request) {
        if (request == null || request.passiveEnabled() != null || request.searchEnabled() != null
                || request.memoryRead() != null || request.memoryWrite() != null) {
            requireManager(chatId, userId);
            return;
        }
        requireGroup(chatId);
        if (userId == null || userId.isBlank()) throw new BusinessException(ResultCode.UNAUTHORIZED);
        ImUser user = users.selectById(userId);
        if (user == null || !Boolean.FALSE.equals(user.getIsDeleted())) throw new BusinessException(ResultCode.FORBIDDEN);
        Integer managers = jdbc.queryForObject("SELECT COUNT(*) FROM im_group_member m JOIN im_group_chat g ON g.id=m.group_id "
                        + "WHERE g.chat_id=? AND g.is_deleted=0 AND m.user_id=? AND m.is_deleted=0 "
                        + "AND m.member_role IN ('OWNER','ADMIN')", Integer.class, chatId, userId);
        if (managers != null && managers > 0) return;
        requireManager(chatId, userId);
    }

    /** 缺少控制文档时始终是同一个默认版本，不能每次读生成随机值。 */
    public String generation(String chatId) {
        Document document = control(chatId);
        return document == null ? "0" : document.getString("generation") == null ? "0" : document.getString("generation");
    }

    public boolean optedOut(String chatId, String userId) {
        Document document = mongo.findById(scope(chatId) + ":" + component(userId), Document.class, PRIVACY);
        return document != null && Boolean.TRUE.equals(document.getBoolean("optout"));
    }

    /** 调用方先持久拒绝再清理 sidecar；恢复时先允许 sidecar 再持久 false。 */
    public void setOptOut(String chatId, String userId, boolean optout) {
        requireMember(chatId, userId);
        mongo.upsert(Query.query(Criteria.where("_id").is(scope(chatId) + ":" + component(userId))),
                metadata(chatId).set("userId", userId).set("optout", optout), PRIVACY);
    }

    /** 内部受信任 API；HTTP 调用必须先 requireManager，不能接收浏览器 userId。 */
    public void updatePolicy(String chatId, GroupUpdate request) {
        requireGroup(chatId);
        GroupPolicy configured = requireConfigured(chatId);
        if (request == null) throw new BusinessException(ResultCode.PARAM_ERROR);
        if (Boolean.TRUE.equals(request.enabled()) && !configured.isEnabled()
                || Boolean.TRUE.equals(request.passiveEnabled()) && !configured.isPassiveEnabled()
                || Boolean.TRUE.equals(request.searchEnabled()) && !configured.isSearchEnabled()
                || Boolean.TRUE.equals(request.memoryRead()) && !configured.isMemoryRead()
                || Boolean.TRUE.equals(request.memoryWrite()) && !configured.isMemoryWrite()) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        Update update = metadata(chatId).set("generation", UUID.randomUUID().toString());
        set(update, "enabled", request.enabled());
        set(update, "passiveEnabled", request.passiveEnabled());
        set(update, "searchEnabled", request.searchEnabled());
        set(update, "memoryRead", request.memoryRead());
        set(update, "memoryWrite", request.memoryWrite());
        mongo.upsert(controlQuery(chatId), update, CONTROL);
    }

    public void bumpGeneration(String chatId) {
        requireGroup(chatId);
        mongo.upsert(controlQuery(chatId), metadata(chatId).set("generation", UUID.randomUUID().toString()), CONTROL);
    }

    /** 清空记忆先 blockMemory(true)，删除成功才 false；每次更改同时取消在途任务。 */
    public void blockMemory(String chatId, boolean blocked) {
        requireGroup(chatId);
        mongo.upsert(controlQuery(chatId), metadata(chatId).set("memoryBlocked", blocked)
                .set("generation", UUID.randomUUID().toString()), CONTROL);
    }

    /** 清空操作带独立 token；旧请求完成不能解除更新请求的屏蔽。 */
    public String beginMemoryClear(String chatId) {
        requireGroup(chatId);
        requireConfigured(chatId);
        String operation = UUID.randomUUID().toString();
        mongo.upsert(controlQuery(chatId), metadata(chatId).set("memoryBlocked", true)
                .set("memoryOperation", operation).set("generation", operation), CONTROL);
        return operation;
    }

    public void finishMemoryClear(String chatId, String operation) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(scope(chatId)).and("memoryOperation").is(operation)),
                metadata(chatId).set("memoryBlocked", false).set("generation", UUID.randomUUID().toString()), CONTROL);
    }

    /** 无论退出或恢复，跨服务操作未完成之前保持拒绝；完成时按token CAS。 */
    public String beginPrivacy(String chatId, String userId) {
        requireMember(chatId, userId);
        requireConfigured(chatId);
        String operation = UUID.randomUUID().toString();
        mongo.upsert(Query.query(Criteria.where("_id").is(scope(chatId) + ":" + component(userId))),
                metadata(chatId).set("userId", userId).set("optout", true).set("operation", operation), PRIVACY);
        bumpGeneration(chatId);
        return operation;
    }

    public void finishPrivacy(String chatId, String userId, String operation, boolean optout) {
        mongo.updateFirst(Query.query(Criteria.where("_id").is(scope(chatId) + ":" + component(userId))
                        .and("operation").is(operation)), metadata(chatId).set("optout", optout), PRIVACY);
    }

    public boolean memoryBlocked(String chatId) {
        Document document = control(chatId);
        return document != null && Boolean.TRUE.equals(document.getBoolean("memoryBlocked"));
    }

    /** 管理展示不依赖全局运行开关，但仍要求有效群；不返回 managerIds。 */
    public PolicyView view(String chatId) {
        requireGroup(chatId);
        GroupPolicy configured = requireConfigured(chatId);
        GroupPolicy merged = merged(chatId, configured);
        return new PolicyView(merged.isEnabled(), merged.isPassiveEnabled(), merged.isSearchEnabled(),
                merged.isMemoryRead(), merged.isMemoryWrite(), merged.getTimeZone(), merged.getQuietStart(), merged.getQuietEnd(),
                configured.isEnabled(), properties.isEnabled());
    }

    private GroupPolicy merged(String chatId, GroupPolicy configured) {
        Document document = control(chatId);
        GroupPolicy result = new GroupPolicy();
        result.setEnabled(configured.isEnabled() && permitted(document, "enabled"));
        // Mongo 只能收窄适用于所有群的默认配置。
        result.setPassiveEnabled(configured.isPassiveEnabled() && permitted(document, "passiveEnabled"));
        result.setSearchEnabled(configured.isSearchEnabled() && permitted(document, "searchEnabled"));
        boolean blocked = document != null && Boolean.TRUE.equals(document.getBoolean("memoryBlocked"));
        result.setMemoryRead(!blocked && configured.isMemoryRead() && permitted(document, "memoryRead"));
        result.setMemoryWrite(!blocked && configured.isMemoryWrite() && permitted(document, "memoryWrite"));
        result.setManagerIds(configured.getManagerIds() == null ? new HashSet<>() : new HashSet<>(configured.getManagerIds()));
        result.setKeywords(configured.getKeywords() == null ? new ArrayList<>() : new ArrayList<>(configured.getKeywords()));
        result.setPassiveProbability(configured.getPassiveProbability());
        result.setWakeMode(configured.getWakeMode());
        result.setTimeZone(configured.getTimeZone());
        result.setQuietStart(configured.getQuietStart());
        result.setQuietEnd(configured.getQuietEnd());
        return result;
    }

    private static boolean permitted(Document document, String field) {
        return document == null || !document.containsKey(field) || Boolean.TRUE.equals(document.getBoolean(field));
    }

    private GroupPolicy requireConfigured(String chatId) {
        GroupPolicy configured = properties.getDefaultGroup();
        if (configured == null) throw new BusinessException(ResultCode.FORBIDDEN);
        return configured;
    }

    private void requireGroup(String chatId) {
        if (groupId(chatId) == null) throw new BusinessException(ResultCode.FORBIDDEN);
    }

    private ImGroupChat group(String chatId) {
        if (chatId == null || chatId.isBlank()) return null;
        return groups.selectOne(new LambdaQueryWrapper<ImGroupChat>().eq(ImGroupChat::getChatId, chatId)
                .eq(ImGroupChat::getIsDeleted, false).last("limit 1"));
    }

    private Document control(String chatId) {
        return mongo.findById(scope(chatId), Document.class, CONTROL);
    }

    private Query controlQuery(String chatId) {
        return Query.query(Criteria.where("_id").is(scope(chatId)));
    }

    private Update metadata(String chatId) {
        return new Update().set("environment", properties.getEnvironment()).set("botId", properties.getBotId())
                .set("chatId", chatId).set("updatedAt", Instant.now());
    }

    private String scope(String chatId) {
        return component(properties.getEnvironment()) + ":" + component(properties.getBotId()) + ":" + component(chatId);
    }

    private static String component(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Hermes scope required");
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static void set(Update update, String field, Boolean value) {
        if (value != null) update.set(field, value);
    }

    public record PolicyView(boolean enabled, boolean passiveEnabled, boolean searchEnabled, boolean memoryRead,
                             boolean memoryWrite, String timeZone, LocalTime quietStart, LocalTime quietEnd,
                             boolean configuredEnabled, boolean globallyEnabled) { }
}
