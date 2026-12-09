package io.github.xiaotang.novartc.server.service;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.controller.GroupController.Request;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroupManagementServiceTest {
    private JdbcTemplate jdbc;
    private MessagePersistenceService persistence;
    private GroupManagementService service;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        persistence = mock(MessagePersistenceService.class);
        service = new GroupManagementService(jdbc, mock(UserRelationCacheService.class), mock(MinioUrlResolver.class), persistence);
    }

    @Test
    void groupNumberHasTenNonZeroDigits() {
        for (int i = 0; i < 100; i++) {
            assertTrue(GroupManagementService.randomGroupNumber().matches("[1-9]{10}"));
        }
    }

    @Test
    void ordinaryMemberCannotChangeAnnouncement() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq("group"))).thenReturn(List.of("group"));
        when(jdbc.queryForList(contains("SELECT member_role"), eq(String.class), eq("group"), eq("member"))).thenReturn(List.of("MEMBER"));
        Request request = new Request(); request.setGroupId("group"); request.setAnnouncement("notice");
        assertThrows(ApplicationException.class, () -> service.change("member", request, "announcement"));
        verify(jdbc, never()).update(anyString(), any(), any());
    }

    @Test
    void ownerCannotLeaveWithoutTransfer() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq("group"))).thenReturn(List.of("group"));
        when(jdbc.queryForList(contains("SELECT member_role"), eq(String.class), eq("group"), eq("owner"))).thenReturn(List.of("OWNER"));
        Request request = new Request(); request.setGroupId("group");
        assertThrows(ApplicationException.class, () -> service.change("owner", request, "leave"));
    }

    @Test
    void administratorCannotMuteAnotherAdministrator() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq("group"))).thenReturn(List.of("group"));
        when(jdbc.queryForList(contains("SELECT member_role"), eq(String.class), eq("group"), eq("admin"))).thenReturn(List.of("ADMIN"));
        when(jdbc.queryForList(contains("SELECT member_role"), eq(String.class), eq("group"), eq("other"))).thenReturn(List.of("ADMIN"));
        Request request = new Request(); request.setGroupId("group"); request.setUserId("other");
        assertThrows(ApplicationException.class, () -> service.change("admin", request, "mute"));
        verify(jdbc, never()).update(anyString(), any(), any(), any());
    }

    @Test
    void ownerCannotSetExpiredMute() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq("group"))).thenReturn(List.of("group"));
        when(jdbc.queryForList(contains("SELECT member_role"), eq(String.class), eq("group"), eq("owner"))).thenReturn(List.of("OWNER"));
        when(jdbc.queryForList(contains("SELECT member_role"), eq(String.class), eq("group"), eq("member"))).thenReturn(List.of("MEMBER"));
        Request request = new Request(); request.setGroupId("group"); request.setUserId("member"); request.setMuteUntil("2000-01-01T00:00:00Z");
        assertThrows(ApplicationException.class, () -> service.change("owner", request, "mute"));
        verify(jdbc, never()).update(anyString(), any(), any(), any());
    }

    @Test
    void mismatchedOrDissolvedGroupCannotBePersisted() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq("group"), eq("wrong-chat"))).thenReturn(List.of());
        ChatMessage.MsgBody message = ChatMessage.MsgBody.newBuilder().setIsGroup(true)
                .setGroupChatInfo(ChatMessage.GroupChatInfo.newBuilder().setGroupId("group").setChatId("wrong-chat")).build();
        assertThrows(ApplicationException.class, () -> service.persistGroupMessage(message, "sender"));
        verifyNoInteractions(persistence);
    }
}
