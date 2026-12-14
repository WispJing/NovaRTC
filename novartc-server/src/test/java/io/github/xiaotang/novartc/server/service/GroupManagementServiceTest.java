package io.github.xiaotang.novartc.server.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.common.util.MessageIdUtil;
import io.github.xiaotang.novartc.server.controller.GroupController.Request;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.mapper.ImFriendMapper;
import io.github.xiaotang.novartc.server.mapper.ImGroupChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImGroupMemberMapper;
import io.github.xiaotang.novartc.server.mapper.ImSingleChatMapper;
import io.github.xiaotang.novartc.server.mapper.ImUserMapper;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.service.impl.MessagePersistenceServiceImpl;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GroupManagementServiceTest {
    private ImGroupChatMapper groups;
    private ImGroupMemberMapper members;
    private MessagePersistenceService persistence;
    private GroupManagementService service;

    @BeforeEach
    void setUp() {
        groups = mock(ImGroupChatMapper.class);
        members = mock(ImGroupMemberMapper.class);
        persistence = mock(MessagePersistenceService.class);
        service = new GroupManagementService(groups, members, mock(ImUserMapper.class),
                mock(UserRelationCacheService.class), mock(MinioUrlResolver.class),
                persistence, mock(RealtimeEventService.class), mock(GroupPresenceService.class));
    }

    @Test
    void groupNumberHasTenNonZeroDigits() {
        for (int i = 0; i < 100; i++) {
            assertTrue(GroupManagementService.randomGroupNumber().matches("[1-9]{10}"));
        }
    }

    @Test
    void ordinaryMemberCannotChangeAnnouncement() {
        when(groups.lockGroup("group")).thenReturn("group");
        when(members.selectActiveRole("group", "member")).thenReturn("MEMBER");
        Request request = new Request(); request.setGroupId("group"); request.setAnnouncement("notice");
        assertThrows(ApplicationException.class, () -> service.change("member", request, "announcement"));
        verify(groups, never()).updateAnnouncement(any(), any());
    }

    @Test
    void ownerCannotLeaveWithoutTransfer() {
        when(groups.lockGroup("group")).thenReturn("group");
        when(members.selectActiveRole("group", "owner")).thenReturn("OWNER");
        Request request = new Request(); request.setGroupId("group");
        assertThrows(ApplicationException.class, () -> service.change("owner", request, "leave"));
    }

    @Test
    void administratorCannotMuteAnotherAdministrator() {
        when(groups.lockGroup("group")).thenReturn("group");
        when(members.selectActiveRole("group", "admin")).thenReturn("ADMIN");
        when(members.selectActiveRole("group", "other")).thenReturn("ADMIN");
        Request request = new Request(); request.setGroupId("group"); request.setUserId("other");
        assertThrows(ApplicationException.class, () -> service.change("admin", request, "mute"));
        verify(members, never()).updateMuteUntil(any(), any(), any());
    }

    @Test
    void ownerCannotSetExpiredMute() {
        when(groups.lockGroup("group")).thenReturn("group");
        when(members.selectActiveRole("group", "owner")).thenReturn("OWNER");
        when(members.selectActiveRole("group", "member")).thenReturn("MEMBER");
        Request request = new Request(); request.setGroupId("group"); request.setUserId("member"); request.setMuteUntil("2000-01-01T00:00:00Z");
        assertThrows(ApplicationException.class, () -> service.change("owner", request, "mute"));
        verify(members, never()).updateMuteUntil(any(), any(), any());
    }

    @Test
    void mismatchedOrDissolvedGroupCannotBePersisted() {
        when(groups.lockGroupChat("group", "wrong-chat")).thenReturn(null);
        ChatMessage.MsgBody message = ChatMessage.MsgBody.newBuilder().setIsGroup(true)
                .setGroupChatInfo(ChatMessage.GroupChatInfo.newBuilder().setGroupId("group").setChatId("wrong-chat")).build();
        assertThrows(ApplicationException.class, () -> service.persistGroupMessage(message, "sender"));
        verifyNoInteractions(persistence);
    }

    @Nested
    class GroupMessageMentions {
        private final IMMessageRepository messages = mock(IMMessageRepository.class);
        private MessagePersistenceServiceImpl storage;

        @BeforeEach
        void setUpPersistence() {
            // select(getUserId) 会在真实调用 mapper 前解析 MyBatis 实体元数据。
            TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "test"), ImGroupMember.class);
            ImGroupChat group = new ImGroupChat();
            group.setId("group");
            group.setChatId("chat");
            when(groups.selectById("group")).thenReturn(group);
            when(members.selectCount(any())).thenReturn(1L);
            ImUserMapper users = mock(ImUserMapper.class);
            when(users.selectById("sender")).thenReturn(new ImUser());
            storage = new MessagePersistenceServiceImpl(messages, mock(ChatSeqService.class),
                    mock(MessageIdUtil.class), mock(MinioUrlResolver.class), mock(ImSingleChatMapper.class),
                    groups, members, mock(ImFriendMapper.class), users);
        }

        @Test
        void ordinaryMemberCanMentionCurrentMemberWithoutDuplicateRecipients() {
            when(members.selectList(any())).thenReturn(List.of(member("recipient")));
            ChatMessage.MsgBody response = storage.persist(groupMessage().addMentionUserIds("recipient")
                    .addMentionUserIds("recipient").build(), "sender");

            assertFalse(response.getMentionAll());
            assertEquals(List.of("recipient"), response.getMentionUserIdsList());
            IMMessage persisted = storedMessage();
            assertEquals(List.of("recipient"), persisted.getMentionUserIds());
            assertEquals(0, response.getMentionSpansCount());
            assertFalse(JacksonUtil.toObject(persisted.getContentJson(), Map.class).containsKey("mentionSpans"));
        }

        @Test
        void nonMemberTargetIsRejectedBeforeInsert() {
            when(members.selectList(any())).thenReturn(List.of());
            ApplicationException error = assertThrows(ApplicationException.class, () -> storage.persist(
                    groupMessage().addMentionUserIds("outsider").build(), "sender"));

            assertEquals("只能提及当前群聊的成员", error.getMessage());
            verifyNoInteractions(messages);
        }

        @Test
        void ordinaryMemberCannotMentionEveryone() {
            when(members.selectActiveRole("group", "sender")).thenReturn("MEMBER");
            ApplicationException error = assertThrows(ApplicationException.class,
                    () -> storage.persist(groupMessage().setMentionAll(true).build(), "sender"));

            assertEquals("仅群主或管理员可以提及所有人", error.getMessage());
            verifyNoInteractions(messages);
        }

        @Test
        void administratorMentionEveryonePersistsSnapshotWithoutSender() {
            when(members.selectActiveRole("group", "sender")).thenReturn("ADMIN");
            when(members.selectList(any())).thenReturn(List.of(member("sender"), member("alice"), member("bob")));
            ChatMessage.MsgBody response = storage.persist(groupMessage().setMentionAll(true).build(), "sender");

            List<String> expected = List.of("alice", "bob");
            assertTrue(response.getMentionAll());
            assertEquals(expected, response.getMentionUserIdsList());
            IMMessage persisted = storedMessage();
            assertEquals(Boolean.TRUE, persisted.getMentionAll());
            assertEquals(expected, persisted.getMentionUserIds());
            Map<?, ?> content = JacksonUtil.toObject(persisted.getContentJson(), Map.class);
            assertEquals(Boolean.TRUE, content.get("mentionAll"));
            assertEquals(expected, content.get("mentionUserIds"));
        }

        @Test
        void utf16SpansAreStoredWithTextAndImageAndReplayedUntilRecall() {
            when(members.selectActiveRole("group", "sender")).thenReturn("ADMIN");
            when(members.selectList(any())).thenReturn(List.of(member("sender"), member("alice"), member("bob")));
            String text = "😀@Alice Smith、@所有人";
            ChatMessage.MentionSpan alice = span(2, 12, "alice", false);
            ChatMessage.MentionSpan all = span(15, 4, "", true);
            ChatMessage.MsgBody request = groupMessage().setClientMessageId("same-message")
                    .setMessageType(ChatMessage.MessageType.TEXT_AND_IMAGE)
                    .setTextAndImageContent(ChatMessage.TextAndImageContent.newBuilder()
                            .setTextContent(ChatMessage.TextContent.newBuilder().setText(text)))
                    .addMentionUserIds("alice").setMentionAll(true).addMentionSpans(alice).addMentionSpans(all).build();

            var sent = storage.persistOnce(request, "sender");
            assertTrue(sent.created());
            assertEquals(List.of(alice, all), sent.message().getMentionSpansList());
            assertEquals(List.of("alice", "bob"), sent.message().getMentionUserIdsList());
            IMMessage persisted = storedMessage();
            Map<?, ?> content = JacksonUtil.toObject(persisted.getContentJson(), Map.class);
            assertEquals(text, content.get("text"));
            assertEquals(List.of(
                    Map.of("start", 2, "length", 12, "userId", "alice", "all", false),
                    Map.of("start", 15, "length", 4, "userId", "", "all", true)), content.get("mentionSpans"));

            when(messages.findById(persisted.getId())).thenReturn(persisted);
            var retried = storage.persistOnce(request, "sender");
            assertFalse(retried.created());
            assertEquals(sent.message(), retried.message());
            verify(members, times(1)).selectList(any());

            persisted.setRecalled(true);
            var recalled = storage.persistOnce(request, "sender");
            assertFalse(recalled.created());
            assertEquals(ChatMessage.MessageType.RECALL, recalled.message().getMessageType());
            assertEquals(0, recalled.message().getMentionSpansCount());
            assertEquals(0, recalled.message().getMentionUserIdsCount());
            assertFalse(recalled.message().getMentionAll());
        }

        @Test
        void invalidRangesAndUndeclaredTargetsAreRejected() {
            when(members.selectList(any())).thenReturn(List.of(member("alice")));
            ChatMessage.MsgBody.Builder message = groupMessage().addMentionUserIds("alice")
                    .setTextContent(ChatMessage.TextContent.newBuilder().setText("😀@Alice @Bob"));
            ChatMessage.MentionSpan alice = span(2, 6, "alice", false);
            ChatMessage.MentionSpan bob = span(9, 4, "alice", false);
            for (List<ChatMessage.MentionSpan> forged : List.of(
                    List.of(span(-1, 6, "alice", false)),
                    List.of(span(1, 6, "alice", false)),
                    List.of(span(2, Integer.MAX_VALUE, "alice", false)),
                    List.of(span(2, 4, "alice", false)),
                    List.of(span(2, 7, "alice", false)),
                    List.of(span(2, 6, "bob", false)),
                    List.of(span(2, 6, "", true)),
                    List.of(alice, alice), List.of(bob, alice))) {
                assertThrows(ApplicationException.class, () -> storage.persist(
                        message.clone().addAllMentionSpans(forged).build(), "sender"));
            }
            verifyNoInteractions(messages);
        }

        @Test
        void allSpansRequireTheFixedTokenAndCannotUseExpandedRecipients() {
            when(members.selectActiveRole("group", "sender")).thenReturn("ADMIN");
            when(members.selectList(any())).thenReturn(List.of(member("bob")));
            ChatMessage.MsgBody.Builder message = groupMessage().setMentionAll(true)
                    .setTextContent(ChatMessage.TextContent.newBuilder().setText("@所有人 @Bob"));
            ChatMessage.MentionSpan all = span(0, 4, "", true);
            assertThrows(ApplicationException.class, () -> storage.persist(
                    message.clone().addMentionSpans(span(5, 4, "", true)).build(), "sender"));
            assertThrows(ApplicationException.class, () -> storage.persist(
                    message.clone().addMentionSpans(span(0, 4, "bob", true)).build(), "sender"));
            assertThrows(ApplicationException.class, () -> storage.persist(
                    message.clone().addMentionSpans(all).addMentionSpans(span(5, 4, "bob", false)).build(), "sender"));
            assertThrows(ApplicationException.class, () -> storage.persist(
                    message.clone().addMentionUserIds("bob").addMentionSpans(span(5, 4, "bob", false)).build(), "sender"));
            verifyNoInteractions(messages);
        }

        @Test
        void forwardingTheTextDoesNotCopyTheSourceMentionSpans() {
            IMMessage source = new IMMessage();
            source.setIsGroup(true);
            source.setGroupId("group");
            source.setChatId("chat");
            source.setMessageType("TEXT");
            source.setContentJson(JacksonUtil.toJson(Map.of("text", "@Alice", "mentionUserIds", List.of("alice"),
                    "mentionSpans", List.of(Map.of("start", 0, "length", 6, "userId", "alice", "all", false)))));
            when(messages.findByMessageId("source")).thenReturn(source);
            ChatMessage.MsgBody.Builder forwarded = groupMessage().setForwardMessageId("source")
                    .setTextContent(ChatMessage.TextContent.newBuilder().setText("@Alice"));
            assertThrows(ApplicationException.class, () -> storage.persist(forwarded.clone()
                    .addMentionSpans(span(0, 6, "alice", false)).build(), "sender"));
            ChatMessage.MsgBody response = storage.persist(forwarded.build(), "sender");
            assertEquals(0, response.getMentionSpansCount());
            assertEquals(0, response.getMentionUserIdsCount());
            assertEquals(Map.of("text", "@Alice"), JacksonUtil.toObject(storedMessage().getContentJson(), Map.class));
        }

        private ChatMessage.MentionSpan span(int start, int length, String userId, boolean all) {
            return ChatMessage.MentionSpan.newBuilder().setStart(start).setLength(length).setUserId(userId).setAll(all).build();
        }

        private ChatMessage.MsgBody.Builder groupMessage() {
            return ChatMessage.MsgBody.newBuilder().setIsGroup(true)
                    .setMessageType(ChatMessage.MessageType.TEXT)
                    .setGroupChatInfo(ChatMessage.GroupChatInfo.newBuilder().setGroupId("group").setChatId("chat"))
                    .setTextContent(ChatMessage.TextContent.newBuilder().setText("hello"));
        }

        private ImGroupMember member(String userId) {
            ImGroupMember member = new ImGroupMember();
            member.setUserId(userId);
            return member;
        }

        private IMMessage storedMessage() {
            ArgumentCaptor<IMMessage> captor = ArgumentCaptor.forClass(IMMessage.class);
            verify(messages).insert(captor.capture());
            return captor.getValue();
        }
    }
}
