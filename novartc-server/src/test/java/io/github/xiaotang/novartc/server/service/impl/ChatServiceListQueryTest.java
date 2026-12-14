package io.github.xiaotang.novartc.server.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.server.repository.mongodb.ChatNotificationPreferencesRepository;
import io.github.xiaotang.novartc.server.config.MinioProperties;
import io.github.xiaotang.novartc.server.config.UserContextHolder;
import io.github.xiaotang.novartc.server.dto.ChatInfoVO;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import io.github.xiaotang.novartc.server.entity.mysql.ImSingleChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.mapper.ImFileMapper;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.queue.common.UserRouteService;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.repository.mongodb.IMReadStatusRepository;
import io.github.xiaotang.novartc.server.service.IImGroupChatService;
import io.github.xiaotang.novartc.server.service.IImGroupMemberService;
import io.github.xiaotang.novartc.server.service.IImSingleChatService;
import io.github.xiaotang.novartc.server.service.IImUserService;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import io.github.xiaotang.novartc.server.util.MinioUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatServiceListQueryTest {

    @Mock
    private IImUserService imUserService;
    @Mock
    private IImSingleChatService imSingleChatService;
    @Mock
    private IImGroupChatService imGroupChatService;
    @Mock
    private IImGroupMemberService imGroupMemberService;
    @Mock
    private IMMessageRepository imMessageRepository;
    @Mock
    private IMReadStatusRepository imReadStatusRepository;
    @Mock
    private UserRouteService userRouteService;
    @Mock
    private ChatDispatchService chatDispatchService;
    @Mock
    private ImFileMapper imFileMapper;
    @Mock
    private MinioUtil minioUtil;
    @Mock
    private MinioUrlResolver minioUrlResolver;
    @Mock
    private ChatNotificationPreferencesRepository chatNotificationPreferencesRepository;

    private ChatServiceImpl chatService;

    @BeforeEach
    void setUp() {
        UserContextHolder.setUserId("user-1");
        chatService = new ChatServiceImpl(
                imUserService, imSingleChatService, imGroupChatService, imGroupMemberService,
                imMessageRepository, imReadStatusRepository, userRouteService, chatDispatchService,
                imFileMapper, minioUtil, new MinioProperties(), minioUrlResolver,
                org.mockito.Mockito.mock(io.github.xiaotang.novartc.server.hermes.application.HermesService.class),
                chatNotificationPreferencesRepository
        );
        chatService.setRealtimeEvents(org.mockito.Mockito.mock(io.github.xiaotang.novartc.server.service.RealtimeEventService.class));
    }

    @AfterEach
    void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    void chatListShouldLoadSummariesInBatchAndKeepResultSemantics() {
        ImSingleChat singleChat = new ImSingleChat();
        singleChat.setChatId("chat-single");
        singleChat.setUser1Id("user-1");
        singleChat.setUser2Id("user-2");
        ImUser peer = new ImUser();
        peer.setId("user-2");
        peer.setUsername("好友");
        peer.setUserNum("10002");

        ImGroupMember membership = new ImGroupMember();
        membership.setGroupId("group-1");
        membership.setUserId("user-1");
        ImGroupChat groupChat = new ImGroupChat();
        groupChat.setId("group-1");
        groupChat.setChatId("chat-group");
        groupChat.setGroupNum("20001");
        groupChat.setGroupName("测试群");

        IMMessage singleLatest = message("chat-single", "你好", "TEXT", Instant.parse("2026-09-12T01:00:00Z"));
        IMMessage groupLatest = message("chat-group", null, "IMAGE", null);
        groupLatest.setClientTime(Instant.parse("2026-09-12T02:00:00Z"));

        when(imSingleChatService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(singleChat));
        when(imUserService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(peer));
        when(imGroupMemberService.speakingStates("user-1")).thenReturn(List.of(
                new io.github.xiaotang.novartc.server.mapper.ImGroupMemberMapper.SpeakingState("group-1", "MEMBER", false, null)));
        when(imGroupMemberService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(membership));
        when(imGroupChatService.list(any(LambdaQueryWrapper.class))).thenReturn(List.of(groupChat));
        when(userRouteService.getUserInstances(anyString())).thenReturn(Set.of());
        when(imMessageRepository.findLatestByChatIds(anyList()))
                .thenReturn(Map.of("chat-single", singleLatest, "chat-group", groupLatest));
        Map<String, List<String>> messageIds = Map.of(
                "chat-single", List.of("single-read", "single-unread"),
                "chat-group", List.of("group-read", "group-unread-1", "group-unread-2")
        );
        doAnswer(invocation -> {
            Consumer<List<String>> consumer = invocation.getArgument(4);
            consumer.accept(messageIds.get(invocation.getArgument(0)));
            return null;
        }).when(imMessageRepository).forEachOtherUserMessageIdBatch(anyString(), eq("user-1"),
                eq(null), anyInt(), any());
        when(imMessageRepository.findMentionMessageIdsByChatIds(List.of("chat-group"), "user-1"))
                .thenReturn(Map.of("chat-group", List.of("group-read", "group-unread-1")));
        when(imReadStatusRepository.findReadMessageIds(eq("user-1"), anyList()))
                .thenReturn(Set.of("single-read", "group-read"));
        when(chatNotificationPreferencesRepository.findMutedChatIds("user-1"))
                .thenReturn(Set.of("chat-group"));

        List<ChatInfoVO> result = chatService.chatList();

        assertThat(result).extracting(ChatInfoVO::getChatId)
                .containsExactly("chat-group", "chat-single");
        assertThat(result.get(0).getLastMessage()).isEqualTo("[图片]");
        assertThat(result.get(0).getLastMessageTime()).isEqualTo(groupLatest.getClientTime());
        assertThat(result.get(0).getUnreadCount()).isEqualTo(2);
        assertThat(result.get(0).isMuted()).isTrue();
        assertThat(result.get(0).getUnreadMentionMessageIds()).containsExactly("group-unread-1");
        assertThat(result.get(1).getLastMessage()).isEqualTo("你好");
        assertThat(result.get(1).getUnreadCount()).isEqualTo(1);
        assertThat(result.get(1).isMuted()).isFalse();
        assertThat(result.get(1).getUnreadMentionMessageIds()).isEmpty();

        verify(imMessageRepository).findLatestByChatIds(argThat(chatIds ->
                chatIds.size() == 2 && chatIds.containsAll(List.of("chat-single", "chat-group"))));
        verify(chatNotificationPreferencesRepository).findMutedChatIds("user-1");
        verify(imMessageRepository).findMentionMessageIdsByChatIds(List.of("chat-group"), "user-1");
        verify(imReadStatusRepository).findReadMessageIds("user-1", List.of("group-read", "group-unread-1"));
        verify(imMessageRepository, never()).findHistory(anyString(), any(), anyInt());
    }

    @Test
    void muteUsesAuthenticatedUserAndCanonicalSingleChatId() {
        ImSingleChat singleChat = new ImSingleChat();
        singleChat.setChatId("canonical-chat-id");
        when(imSingleChatService.getOne(any(LambdaQueryWrapper.class))).thenReturn(singleChat);
        when(chatNotificationPreferencesRepository.setMuted("user-1", "canonical-chat-id", true)).thenReturn(true);

        assertThat(chatService.setMuted("CANONICAL-CHAT-ID", true)).isTrue();
        verify(chatNotificationPreferencesRepository).setMuted("user-1", "canonical-chat-id", true);
        verifyNoInteractions(imGroupChatService, imGroupMemberService);
    }

    @Test
    void muteRejectsNonMembersAndMissingFieldsBeforeWritingPreferences() {
        ImGroupChat groupChat = new ImGroupChat();
        groupChat.setId("group-1");
        groupChat.setChatId("chat-group");
        when(imGroupChatService.getOne(any(LambdaQueryWrapper.class))).thenReturn(groupChat);

        assertThatThrownBy(() -> chatService.setMuted("chat-group", true))
                .isInstanceOf(ApplicationException.class).hasMessage("无权访问该会话");
        assertThatThrownBy(() -> chatService.setMuted("chat-group", null))
                .isInstanceOf(ApplicationException.class).hasMessage("免打扰状态不能为空");
        assertThatThrownBy(() -> chatService.setMuted(" ", false))
                .isInstanceOf(ApplicationException.class).hasMessage("会话标识不能为空");
        verifyNoInteractions(chatNotificationPreferencesRepository);
    }

    private IMMessage message(String chatId, String text, String type, Instant serverTime) {
        IMMessage message = new IMMessage();
        message.setChatId(chatId);
        message.setMessageText(text);
        message.setMessageType(type);
        message.setServerTime(serverTime);
        return message;
    }
}
