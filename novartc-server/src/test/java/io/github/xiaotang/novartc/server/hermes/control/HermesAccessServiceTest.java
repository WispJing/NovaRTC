package io.github.xiaotang.novartc.server.hermes.control;

import io.github.xiaotang.novartc.common.exception.BusinessException;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import io.github.xiaotang.novartc.server.mapper.ImGroupChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImGroupMemberMapper;
import io.github.xiaotang.novartc.server.mapper.ImUserMapper;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HermesAccessServiceTest {
    private final HermesProperties properties = new HermesProperties();
    private final ImGroupChatMapper groups = mock(ImGroupChatMapper.class);
    private final ImGroupMemberMapper members = mock(ImGroupMemberMapper.class);
    private final ImUserMapper users = mock(ImUserMapper.class);
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final HermesAccessService access = new HermesAccessService(properties, groups, members, users, mongo, jdbc);

    @BeforeEach
    void setup() {
        ImGroupChat group = new ImGroupChat();
        group.setId("group");
        when(groups.selectOne(any())).thenReturn(group);
        ImUser user = new ImUser();
        user.setIsDeleted(false);
        user.setIsAdmin(false);
        when(users.selectById("user")).thenReturn(user);
    }

    @Test
    void groupManagerMayChangeOnlyEnabledButNotManageMemory() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("chat"), eq("user"))).thenReturn(1);
        assertDoesNotThrow(() -> access.requirePolicyManager("chat", "user", new GroupUpdate(true, null, null, null, null)));
        assertThrows(BusinessException.class, () -> access.requirePolicyManager("chat", "user", new GroupUpdate(true, false, null, null, null)));
        assertThrows(BusinessException.class, () -> access.requireManager("chat", "user"));
    }

    @Test
    void ordinaryMemberCannotChangeEnabled() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq("chat"), eq("user"))).thenReturn(0);
        assertThrows(BusinessException.class, () -> access.requirePolicyManager("chat", "user", new GroupUpdate(true, null, null, null, null)));
    }

    @Test
    void platformAdministratorRetainsFullPolicyAccess() {
        ImUser admin = new ImUser();
        admin.setIsDeleted(false);
        admin.setIsAdmin(true);
        when(users.selectById("user")).thenReturn(admin);
        assertDoesNotThrow(() -> access.requirePolicyManager("chat", "user", new GroupUpdate(true, true, true, true, true)));
        assertDoesNotThrow(() -> access.requireManager("chat", "user"));
    }

    @Test
    void legacyGroupConfigurationFailsEvenWhenGloballyDisabled() {
        properties.getGroups().put("old-chat", new HermesProperties.GroupPolicy());
        assertThrows(IllegalStateException.class, properties::validate);
    }

    @Test
    void defaultsApplyToMultipleGroupsAndMongoOverridesStayIsolated() {
        properties.setEnabled(true);
        properties.getDefaultGroup().setPassiveEnabled(true);
        when(mongo.findById(anyString(), eq(Document.class), eq("hermes_control")))
                .thenAnswer(invocation -> ((String) invocation.getArgument(0)).endsWith(":Y2hhdDE")
                        ? new Document("enabled", false) : null);
        assertNull(access.policy("chat1"));
        assertTrue(access.policy("chat2").isPassiveEnabled());
        assertTrue(access.policy("new-chat").isEnabled());
    }

    @Test
    void globalDisableAndDefaultUpperBoundCannotBeBypassed() {
        properties.setEnabled(false);
        assertNull(access.policy("chat"));
        access.updatePolicy("chat", new GroupUpdate(true, null, null, null, null));
        assertNull(access.policy("chat"));
        properties.getDefaultGroup().setEnabled(false);
        assertThrows(BusinessException.class,
                () -> access.updatePolicy("chat", new GroupUpdate(true, null, null, null, null)));
    }

    @Test
    void missingGroupsAreRejectedEvenForPlatformAdministrator() {
        when(groups.selectOne(any())).thenReturn(null);
        properties.setEnabled(true);
        assertNull(access.policy("invalid"));
        assertThrows(BusinessException.class, () -> access.view("invalid"));
        assertThrows(BusinessException.class, () -> access.requireManager("invalid", "user"));
        assertThrows(BusinessException.class,
                () -> access.updatePolicy("invalid", new GroupUpdate(false, null, null, null, null)));
    }

    @Test
    void defaultDelegateMustBeMemberOfTargetGroup() {
        properties.getDefaultGroup().getManagerIds().add("user");
        when(members.selectCount(any())).thenReturn(0L, 1L);
        assertThrows(BusinessException.class, () -> access.requireManager("chat1", "user"));
        assertDoesNotThrow(() -> access.requireManager("chat2", "user"));
    }

    @Test
    void oldMemoryClearCannotFinishNewerOperation() {
        access.finishMemoryClear("chat", "old-token");
        ArgumentCaptor<Query> query = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(query.capture(), update.capture(), eq("hermes_control"));
        assertEquals("old-token", query.getValue().getQueryObject().get("memoryOperation"));
        assertEquals(false, ((Document) update.getValue().getUpdateObject().get("$set")).get("memoryBlocked"));
    }

    @Test
    void policyUpdateChangesGeneration() {
        access.updatePolicy("chat", new GroupUpdate(false, null, null, null, null));
        ArgumentCaptor<Update> update = ArgumentCaptor.forClass(Update.class);
        verify(mongo).upsert(any(Query.class), update.capture(), eq("hermes_control"));
        Document fields = (Document) update.getValue().getUpdateObject().get("$set");
        assertEquals(false, fields.get("enabled"));
        assertNotNull(fields.getString("generation"));
    }

    @Test
    void viewExposesGlobalAndConfiguredLimits() {
        HermesProperties.GroupPolicy configured = new HermesProperties.GroupPolicy();
        configured.setEnabled(true);
        properties.setDefaultGroup(configured);
        properties.setEnabled(false);
        HermesAccessService.PolicyView view = access.view("chat");
        assertTrue(view.configuredEnabled());
        assertFalse(view.globallyEnabled());
        assertTrue(view.enabled());
    }
}
