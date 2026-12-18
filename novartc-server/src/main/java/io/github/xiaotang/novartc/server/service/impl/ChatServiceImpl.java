package io.github.xiaotang.novartc.server.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.exception.BusinessException;
import io.github.xiaotang.novartc.common.result.ResultCode;
import io.github.xiaotang.novartc.common.util.JacksonUtil;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.config.MinioProperties;
import io.github.xiaotang.novartc.server.config.UserContextHolder;
import io.github.xiaotang.novartc.server.dto.ChatDeliveryRequest;
import io.github.xiaotang.novartc.server.dto.ChatHistoryPageVO;
import io.github.xiaotang.novartc.server.dto.ChatHistorySyncPage;
import io.github.xiaotang.novartc.server.dto.ChatHistorySyncRequest;
import io.github.xiaotang.novartc.server.dto.ChatHistoryVO;
import io.github.xiaotang.novartc.server.dto.ChatInfoVO;
import io.github.xiaotang.novartc.server.dto.ChatMessageStatusVO;
import io.github.xiaotang.novartc.server.entity.mongodb.DispatchFields;
import io.github.xiaotang.novartc.server.entity.mongodb.IMMessage;
import io.github.xiaotang.novartc.server.entity.mongodb.MessageFields;
import io.github.xiaotang.novartc.server.hermes.application.HermesService;
import io.github.xiaotang.novartc.server.entity.mysql.ImFile;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImGroupMember;
import io.github.xiaotang.novartc.server.entity.mysql.ImSingleChat;
import io.github.xiaotang.novartc.server.entity.mysql.ImUser;
import io.github.xiaotang.novartc.server.repository.mongodb.ChatNotificationPreferencesRepository;
import io.github.xiaotang.novartc.server.repository.mongodb.IMMessageRepository;
import io.github.xiaotang.novartc.server.repository.mongodb.IMReadStatusRepository;
import io.github.xiaotang.novartc.server.mapper.ImFileMapper;
import io.github.xiaotang.novartc.server.proto.ChatMessage;
import io.github.xiaotang.novartc.server.proto.ChatProtocol;
import io.github.xiaotang.novartc.server.queue.ChatDispatchService;
import io.github.xiaotang.novartc.server.queue.common.UserRouteService;
import io.github.xiaotang.novartc.server.service.ChatHistoryAssembler;
import io.github.xiaotang.novartc.server.service.ChatService;
import io.github.xiaotang.novartc.server.service.IImGroupChatService;
import io.github.xiaotang.novartc.server.service.IImGroupMemberService;
import io.github.xiaotang.novartc.server.service.IImSingleChatService;
import io.github.xiaotang.novartc.server.service.IImUserService;
import io.github.xiaotang.novartc.server.service.RealtimeEventService;
import io.github.xiaotang.novartc.server.util.ClientMessageKey;
import io.github.xiaotang.novartc.server.util.MinioUtil;
import io.github.xiaotang.novartc.server.util.MinioUrlResolver;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * IM 会话服务实现，负责会话列表、历史消息和已读状态处理。
 */
@RequiredArgsConstructor
@Service
public class ChatServiceImpl implements ChatService {
    private static final Logger logger = LoggerFactory.getLogger(ChatServiceImpl.class);
    private final int readBatchSize = 1000;
    private final int messageStatusBatchSize = 100;

    /**
     * 撤回时限（分钟）
     */
    private final long recallWindowMinutes = 2;

    private final IImUserService imUserService;
    private final IImSingleChatService imSingleChatService;
    private final IImGroupChatService imGroupChatService;
    private final IImGroupMemberService imGroupMemberService;
    private final IMMessageRepository imMessageRepository;
    private final IMReadStatusRepository imReadStatusRepository;
    private final ChatHistoryAssembler historyAssembler;
    private final UserRouteService userRouteService;
    private final ChatDispatchService chatDispatchService;
    private final ImFileMapper imFileMapper;
    private final MinioUtil minioUtil;
    private final MinioProperties minioProperties;
    private final MinioUrlResolver minioUrlResolver;
    private final HermesService hermesService;
    private final ChatNotificationPreferencesRepository chatNotificationPreferencesRepository;
    private RealtimeEventService realtimeEvents;

    @Autowired
    void setRealtimeEvents(@Lazy RealtimeEventService realtimeEvents) {
        this.realtimeEvents = realtimeEvents;
    }

    /**
     * 查询当前用户的会话列表，并附带最后一条消息与未读数。
     */
    @Override
    public List<ChatInfoVO> chatList() {
        String currentUserId = UserContextHolder.getUserId();

        List<ImSingleChat> singleChats = imSingleChatService.getByUserId(currentUserId);
        Set<String> targetUserIds = singleChats.stream()
                .map(chat -> resolvePeerUserId(chat, currentUserId))
                .collect(Collectors.toSet());

        Map<String, ImUser> userMap = imUserService.getActiveUserMap(targetUserIds);
        List<ChatInfoVO> result = new ArrayList<>(singleChats.size());
        for (ImSingleChat chat : singleChats) {
            String targetUserId = resolvePeerUserId(chat, currentUserId);
            ImUser targetUser = userMap.get(targetUserId);

            ChatInfoVO vo = new ChatInfoVO();
            vo.setChatType("single");
            vo.setChatId(chat.getChatId());
            vo.setTargetUserId(targetUserId);

            if (targetUser != null) {
                vo.setTitle(targetUser.getUsername());
                vo.setTargetUserNum(targetUser.getUserNum());
                vo.setAvatarUrl(minioUrlResolver.resolve(targetUser.getAvatarUrl()));
                vo.setOnline(isUserOnline(targetUser.getId()));
            } else {
                vo.setTitle("未知用户");
                vo.setOnline(false);
            }

            result.add(vo);
        }

        // 首次连接和重连一次性补齐本人发言权限，不需要逐群请求完整成员列表。
        var speaking = imGroupMemberService.speakingStates(currentUserId).stream()
                .collect(Collectors.toMap(state -> state.groupId(), Function.identity()));
        Set<String> groupIds = speaking.keySet();

        if (!groupIds.isEmpty()) {
            List<ImGroupMember> groupMembers = imGroupMemberService.list(
                    new LambdaQueryWrapper<ImGroupMember>()
                            .in(ImGroupMember::getGroupId, groupIds)
                            .eq(ImGroupMember::getIsDeleted, false)
            );
            Map<String, List<ImGroupMember>> membersByGroupId = groupMembers.stream()
                    .collect(Collectors.groupingBy(ImGroupMember::getGroupId));
            Map<String, Boolean> onlineUserMap = groupMembers.stream()
                    .map(ImGroupMember::getUserId)
                    .distinct()
                    .collect(Collectors.toMap(Function.identity(), this::isUserOnline));

            List<ImGroupChat> groupChats = imGroupChatService.list(
                    new LambdaQueryWrapper<ImGroupChat>()
                            .in(ImGroupChat::getId, groupIds)
                            .eq(ImGroupChat::getIsDeleted, false)
            );

            for (ImGroupChat group : groupChats) {
                ChatInfoVO vo = new ChatInfoVO();
                vo.setChatType("group");
                vo.setChatId(group.getChatId());
                vo.setGroupId(group.getId());
                vo.setGroupNum(group.getGroupNum());
                vo.setTitle(group.getGroupName());
                var state = speaking.get(group.getId());
                vo.setRole(state.role());
                vo.setMuteAll(state.muteAll());
                if (state.muteUntil() != null) {
                    vo.setMuteUntil(state.muteUntil().toInstant(java.time.ZoneOffset.UTC).toString());
                }
                List<ImGroupMember> groupMemberList = membersByGroupId.getOrDefault(group.getId(), List.of());
                vo.setMemberCount(groupMemberList.size());
                vo.setOnlineCount((int) groupMemberList.stream()
                        .map(ImGroupMember::getUserId)
                        .filter(userId -> Boolean.TRUE.equals(onlineUserMap.get(userId)))
                        .count());
                result.add(vo);
            }
        }

        if (!result.isEmpty()) {
            var preferences = chatNotificationPreferencesRepository.findByUserId(currentUserId);
            result.forEach(chat -> {
                chat.setMuted(preferences.mutedChatIds().contains(chat.getChatId()));
                chat.setPinned(preferences.pinnedChatIds().contains(chat.getChatId()));
            });
        }
        fillChatSummaries(result, currentUserId);
        fillUnreadMentions(result, currentUserId);
        return result.stream()
                .sorted(Comparator.comparing(ChatInfoVO::getLastMessageTime, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    @Override
    public boolean setMuted(String chatId, Boolean muted) {
        if (StringUtils.isBlank(chatId)) {
            throw new ApplicationException("会话标识不能为空");
        }
        if (muted == null) {
            throw new ApplicationException("免打扰状态不能为空");
        }
        String currentUserId = UserContextHolder.getUserId();
        ChatAccess access = validateChatAccess(chatId, currentUserId);
        boolean saved = chatNotificationPreferencesRepository.setMuted(currentUserId, access.chatId(), muted);
        realtimeEvents.afterCommit(() -> realtimeEvents.send(currentUserId, "preference",
                Map.of("chatId", access.chatId(), "muted", saved)));
        return saved;
    }

    @Override
    public boolean setPinned(String chatId, Boolean pinned) {
        if (StringUtils.isBlank(chatId)) {
            throw new ApplicationException("会话标识不能为空");
        }
        if (pinned == null) {
            throw new ApplicationException("置顶状态不能为空");
        }
        String currentUserId = UserContextHolder.getUserId();
        ChatAccess access = validateChatAccess(chatId, currentUserId);
        boolean saved = chatNotificationPreferencesRepository.setPinned(currentUserId, access.chatId(), pinned);
        // 旧客户端会把所有 preference 事件当成免打扰变更。
        realtimeEvents.afterCommit(() -> realtimeEvents.send(currentUserId, "pin",
                Map.of("chatId", access.chatId(), "pinned", saved)));
        return saved;
    }

    /**
     * 分页查询指定会话的历史消息，并补充已读状态。
     */
    @Override
    public ChatHistoryPageVO history(String chatId, Long beforeChatSeq, Integer limit) {
        return queryHistory(chatId, beforeChatSeq, limit, true);
    }

    @Override
    public ChatHistoryPageVO historySnapshot(String chatId, Long beforeChatSeq, Integer limit) {
        return queryHistory(chatId, beforeChatSeq, limit, false);
    }

    @Override
    public List<ChatMessageStatusVO> messageStatus(String chatId, List<String> clientMessageIds) {
        if (StringUtils.isBlank(chatId) || clientMessageIds == null || clientMessageIds.isEmpty()
                || clientMessageIds.size() > messageStatusBatchSize) {
            throw new ApplicationException("会话无效或消息标识数量不在 1 至 " + messageStatusBatchSize + " 之间");
        }
        String userId = UserContextHolder.getUserId();
        List<String> documentIds = clientMessageIds.stream().distinct()
                .map(id -> ClientMessageKey.documentId(userId, id)).toList();
        ChatAccess access = validateChatAccess(chatId, userId);
        // 只按本人、会话和幂等键确认入库，不重新计算原帧指纹；查询异常不能降级为未找到。
        Map<String, IMMessage> results = imMessageRepository.findSendResults(access.chatId(), userId, documentIds)
                .stream().collect(Collectors.toMap(IMMessage::getClientMessageId, Function.identity()));
        return clientMessageIds.stream().map(id -> {
            IMMessage message = results.get(id);
            if (message == null) {
                return new ChatMessageStatusVO(id, ChatMessageStatusVO.Status.NOT_FOUND, null, null);
            }
            ChatMessageStatusVO.Status status = Boolean.TRUE.equals(message.getRecalled())
                    ? ChatMessageStatusVO.Status.RECALLED : ChatMessageStatusVO.Status.SENT;
            return new ChatMessageStatusVO(id, status, message.getMessageId(), message.getChatSeq());
        }).toList();
    }

    @Override
    public void confirmDelivery(String chatId, List<String> messageIds, String deviceId) {
        if (deviceId != null && !ChatDeliveryRequest.DEVICE_ID.matcher(deviceId).matches()) {
            throw new ApplicationException("送达设备标识无效");
        }
        if (StringUtils.isBlank(chatId) || chatId.length() > ChatDeliveryRequest.MAX_ID_LENGTH
                || messageIds == null || messageIds.isEmpty() || messageIds.size() > ChatDeliveryRequest.MAX_BATCH_SIZE
                || messageIds.stream().anyMatch(id -> StringUtils.isBlank(id) || id.length() > ChatDeliveryRequest.MAX_ID_LENGTH)) {
            throw new ApplicationException(ChatDeliveryRequest.INVALID_REQUEST);
        }
        // 只信任已认证的接收人和会话路由；设备标识不参与鉴权或同步断点选择。
        String recipient = UserContextHolder.getUserId();
        String token = UserContextHolder.getToken();
        if (StringUtils.isAnyBlank(recipient, token)) throw new BusinessException(ResultCode.UNAUTHORIZED);
        ImSingleChat chat = accessibleSingleChat(chatId, recipient);
        // 已删除、非成员、群聊均不写入也不透露存在性，避免旧队列永久阻塞。
        if (chat == null || !chatId.equals(chat.getChatId())) return;
        String sender = resolvePeerUserId(chat, recipient);
        if (StringUtils.isBlank(sender) || recipient.equals(sender)) return;

        var delivery = new IMMessage.Delivery(Instant.now(),
                ClientMessageKey.sha256(token.getBytes(StandardCharsets.UTF_8)), UUID.randomUUID().toString());
        String deviceHash = deviceId == null ? null : ClientMessageKey.sha256(
                (recipient + "\n" + deviceId).getBytes(StandardCharsets.UTF_8));
        List<String> confirmed = imMessageRepository.confirmDelivery(chatId, sender, recipient,
                messageIds.stream().distinct().toList(), delivery, deviceHash);
        if (confirmed.isEmpty()) return;
        // 通知只更新发送方状态，不参与正文任务。离线或通知丢失时由历史快照和差量页纠正。
        realtimeEvents.afterCommit(() -> chatDispatchService.dispatch(ChatMessage.MsgBody.newBuilder()
                .setMessageType(ChatMessage.MessageType.DELIVERY_ACK)
                .setMessageId(ChatProtocol.DELIVERY_ID_PREFIX + delivery.batchId())
                .setTimestamp(delivery.confirmedAt().toEpochMilli())
                .setSender(ChatMessage.User.newBuilder().setUserId(recipient))
                .setSingleChatInfo(ChatMessage.SingleChatInfo.newBuilder()
                        .setChatId(chatId).setUser1Id(recipient).setUser2Id(sender))
                .setDeliveryAck(ChatMessage.DeliveryAck.newBuilder().setChatId(chatId).addAllMessageIds(confirmed))
                .build()));
    }

    @Override
    public ChatHistorySyncPage historySync(ChatHistorySyncRequest request) {
        String chatId = request.chatId();
        Long after = request.afterChatSeq();
        Long before = request.beforeChatSeq();
        if (StringUtils.isBlank(chatId) || (after != null && (after < 0 || before != null))
                || (before != null && before <= 0)) {
            throw new ApplicationException("会话或同步游标无效");
        }
        int limit = normalizeLimit(request.limit());
        List<String> ids = request.knownMessageIds();
        if (ids != null && (ids.size() > limit || ids.stream().anyMatch(StringUtils::isBlank))) {
            throw new ApplicationException("缓存消息标识无效");
        }
        Set<String> known = ids == null ? Set.of() : Set.copyOf(ids);
        String user = UserContextHolder.getUserId();
        ChatAccess access = validateChatAccess(chatId, user);
        // 不按客户端 ID 查询，只有当前用户可见的真实分页结果才能参与差量比较。
        List<IMMessage> messages = after == null
                ? imMessageRepository.findHistory(chatId, before, limit + 1)
                : imMessageRepository.findAfter(chatId, after, limit + 1);
        // 同序号跨页会被下一次严格大于/小于查询跳过。连同探测行一起检查，异常时不下发断点。
        for (int i = 1; i < messages.size(); i++) {
            if (messages.get(i - 1).getChatSeq() == messages.get(i).getChatSeq()) {
                throw new ApplicationException("会话消息序号重复，无法安全分页");
            }
        }
        List<ChatHistoryVO> records = historyRecords(access, user, messages.subList(0, Math.min(limit, messages.size())));
        List<ChatHistorySyncPage.Entry> entries = records.stream().map(record -> {
            boolean replyRecalled = record.getReplySummary() instanceof Map<?, ?> reply
                    && Boolean.TRUE.equals(reply.get("recalled"));
            return new ChatHistorySyncPage.Entry(record.getMessageId(), Long.toString(record.getChatSeq()),
                    record.getRead(), record.isDelivered(), record.getRecalled(), replyRecalled,
                    known.contains(record.getMessageId()) ? null : record);
        }).toList();
        boolean hasMore = messages.size() > limit;
        String prefixCount = null;
        // 只在正向尾页核对一次，避免逐页统计整个前缀。限定上界，后续新消息不影响本次比较。
        if (after != null && !hasMore && Boolean.TRUE.equals(request.verifyPrefix())) {
            long through = records.isEmpty() ? after : records.getLast().getChatSeq();
            prefixCount = Long.toString(through == 0 ? 0 : imMessageRepository.countThrough(chatId, through));
        }
        return new ChatHistorySyncPage(chatId, hasMore, entries, prefixCount);
    }

    private ChatHistoryPageVO queryHistory(String chatId, Long beforeChatSeq, Integer limit, boolean markAsRead) {
        String currentUserId = UserContextHolder.getUserId();
        if (StringUtils.isBlank(chatId)) {
            throw new ApplicationException("会话标识不能为空");
        }

        int pageSize = normalizeLimit(limit);
        ChatAccess access = validateChatAccess(chatId, currentUserId);
        if (markAsRead) {
            markReadBatches(chatId, access, currentUserId, null);
        }

        List<IMMessage> messages = imMessageRepository.findHistory(chatId, beforeChatSeq, pageSize + 1);
        boolean hasMore = messages.size() > pageSize;
        List<IMMessage> pageMessages = hasMore ? messages.subList(0, pageSize) : messages;
        return historyAssembler.toPage(chatId, hasMore, historyRecords(access, currentUserId, pageMessages));
    }

    private List<ChatHistoryVO> historyRecords(ChatAccess access, String currentUserId, List<IMMessage> pageMessages) {
        ImSingleChat singleChat = access.singleChat();
        List<String> pageMessageIds = pageMessages.stream()
                .map(IMMessage::getMessageId)
                .filter(StringUtils::isNotBlank)
                .toList();

        Set<String> currentUserReadIds = imReadStatusRepository.findReadMessageIds(currentUserId, pageMessageIds);
        String peerUserId = singleChat == null ? null : resolvePeerUserId(singleChat, currentUserId);
        Set<String> peerReadIds = StringUtils.isBlank(peerUserId)
                ? Set.of()
                : imReadStatusRepository.findReadMessageIds(peerUserId, pageMessageIds);

        List<String> replyIds = pageMessages.stream()
                .filter(message -> !Boolean.TRUE.equals(message.getRecalled()))
                .map(IMMessage::getReplyMessageId)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .toList();
        Map<String, IMMessage> replySources = imMessageRepository.findReplySources(access.chatId(), replyIds);
        return pageMessages.stream()
                .map(message -> toHistoryVO(message, currentUserId, peerReadIds, currentUserReadIds, replySources))
                .toList();
    }

    /**
     * 将当前用户在指定会话中的未读消息批量标记为已读。
     */
    @Override
    public void markRead(String chatId, String throughMessageId) {
        String currentUserId = UserContextHolder.getUserId();
        if (StringUtils.isBlank(chatId)) {
            throw new ApplicationException("会话标识不能为空");
        }
        ChatAccess access = validateChatAccess(chatId, currentUserId);
        Long throughSeq = null;
        if (throughMessageId != null) {
            IMMessage boundary = imMessageRepository.findByMessageId(throughMessageId);
            if (boundary == null || !StringUtils.equals(chatId, boundary.getChatId()) || boundary.getChatSeq() <= 0) {
                throw new ApplicationException("已读边界消息不存在于该会话");
            }
            throughSeq = boundary.getChatSeq();
        }
        markReadBatches(chatId, access, currentUserId, throughSeq);
    }

    private void markReadBatches(String chatId, ChatAccess access, String userId, Long throughSeq) {
        imMessageRepository.forEachOtherUserMessageIdBatch(chatId, userId, throughSeq, readBatchSize,
                batch -> recordRead(access, userId, batch));
    }

    private void recordRead(ChatAccess access, String userId, List<String> messageIds) {
        List<String> inserted = imReadStatusRepository.upsertReadStatuses(userId, messageIds);
        if (inserted.isEmpty()) return;
        var payload = Map.of("chatId", access.chatId(), "messageIds", inserted);
        realtimeEvents.afterCommit(() -> {
            // 本人所有终端同步角标；群内其他成员不接收读者信息。
            realtimeEvents.send(userId, "selfRead", payload);
            if (access.singleChat() != null) {
                realtimeEvents.send(resolvePeerUserId(access.singleChat(), userId), "read", payload);
            }
        });
    }

    @Override
    public List<String> markReadIds(String chatId, List<String> messageIds) {
        String userId = UserContextHolder.getUserId();
        if (StringUtils.isBlank(chatId) || messageIds == null || messageIds.isEmpty()
                || messageIds.size() > 100 || messageIds.stream().anyMatch(StringUtils::isBlank)) {
            throw new ApplicationException("会话或消息标识无效（每批最多100条）");
        }
        ChatAccess access = validateChatAccess(chatId, userId);
        List<String> ids = new ArrayList<>(new LinkedHashSet<>(messageIds));
        List<IMMessage> messages = imMessageRepository.findByChatIdAndMessageIds(chatId, ids);
        Set<String> found = messages.stream().map(IMMessage::getMessageId).collect(Collectors.toSet());
        if (!found.containsAll(ids)) throw new ApplicationException("消息不存在于该会话");
        List<String> otherIds = messages.stream()
                .filter(message -> !StringUtils.equals(userId, message.getSenderId()))
                .map(IMMessage::getMessageId).distinct().toList();
        if (!otherIds.isEmpty()) recordRead(access, userId, otherIds);
        // HTTP 响应仍返回全部已确认的标识，只有回执事件要求增量。
        return otherIds;
    }

    @Override
    public List<String> unreadMessageIds(String chatId) {
        String userId = UserContextHolder.getUserId();
        if (StringUtils.isBlank(chatId)) {
            throw new ApplicationException("会话标识不能为空");
        }
        validateChatAccess(chatId, userId);
        List<String> unread = new ArrayList<>();
        imMessageRepository.forEachOtherUserMessageIdBatch(chatId, userId, null, readBatchSize, batch -> {
            Set<String> read = imReadStatusRepository.findReadMessageIds(userId, batch);
            batch.stream().filter(id -> !read.contains(id)).forEach(unread::add);
        });
        return unread;
    }

    /**
     * 撤回当前用户 2 分钟内发送的消息：校验后删除关联文件、标记撤回并通知对端。
     */
    @Override
    public void recall(String chatId, String messageId) {
        String currentUserId = UserContextHolder.getUserId();
        if (StringUtils.isBlank(chatId) || StringUtils.isBlank(messageId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "会话和消息标识不能为空");
        }

        IMMessage message = imMessageRepository.findByMessageId(messageId);
        if (message == null || !StringUtils.equals(message.getChatId(), chatId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "消息不存在");
        }
        if (!StringUtils.equals(message.getSenderId(), currentUserId)) {
            throw new BusinessException(ResultCode.FORBIDDEN.code(), "只能撤回自己的消息");
        }
        validateChatAccess(chatId, currentUserId);
        if (Boolean.TRUE.equals(message.getRecalled())) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "消息已被撤回");
        }
        Instant serverTime = message.getServerTime() != null ? message.getServerTime() : Instant.EPOCH;
        if (Instant.now().isAfter(serverTime.plus(recallWindowMinutes, ChronoUnit.MINUTES))) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "已超过撤回时限");
        }

        // 不用读取时的旧文档覆盖并发租约；撤回同时取消待分发及死信任务。
        Query active = Query.query(Criteria.where(MessageFields.MESSAGE_ID).is(messageId).and(MessageFields.RECALLED).ne(true));
        Update recall = new Update().set(MessageFields.RECALLED, true).unset(DispatchFields.DISPATCH);
        if (imMessageRepository.updateOne(active, recall) == 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR.code(), "消息已被撤回");
        }
        message.setRecalled(Boolean.TRUE);
        try {
            removeRecalledMessageFile(message);
        } catch (RuntimeException ignored) {
            logger.warn("撤回消息附件清理失败: 消息={}", messageId);
        }
        try {
            hermesService.onRecalled(chatId, messageId);
        } catch (RuntimeException ignored) {
            logger.warn("Hermes 撤回记忆事件提交失败");
        }

        dispatchRecallNotice(message, currentUserId);
        logger.info("消息撤回成功: 用户={}, 会话={}, 消息={}", currentUserId, chatId, messageId);
    }

    /**
     * 删除被撤回消息关联的存储文件（MinIO 对象与 im_file 记录）。
     * 文件删除失败仅记录日志，不阻断撤回本身。
     */
    private void removeRecalledMessageFile(IMMessage message) {
        String fileUrl = resolveMessageFileUrl(message);
        if (StringUtils.isBlank(fileUrl)) {
            return;
        }
        String objectKey = minioUrlResolver.resolveObjectKey(fileUrl);
        ImFile imFile = imFileMapper.selectOne(
                new LambdaQueryWrapper<ImFile>()
                        .eq(ImFile::getUploaderId, message.getSenderId())
                        .and(wrapper -> wrapper
                                .eq(ImFile::getUrl, fileUrl)
                                .or(StringUtils.isNotBlank(objectKey),
                                        nested -> nested.eq(ImFile::getObjectKey, objectKey)))
                        .last("limit 1")
        );
        if (imFile == null) {
            logger.warn("撤回消息未找到关联文件记录: 消息={}, 文件={}", message.getMessageId(), fileUrl);
            return;
        }
        try {
            minioUtil.removeObject(minioProperties.getBucket(), imFile.getObjectKey());
        } catch (RuntimeException e) {
            logger.error("撤回消息删除文件失败: 消息={}, 对象={}", message.getMessageId(), imFile.getObjectKey(), e);
            throw new BusinessException(ResultCode.SERVER_ERROR.code(), "文件删除失败，请稍后重试");
        }
        imFileMapper.deleteById(imFile.getId());
        logger.info("撤回消息已删除关联文件: 消息={}, 对象={}", message.getMessageId(), imFile.getObjectKey());
    }

    /**
     * 从消息内容 JSON 中提取关联文件地址（图片/文件/视频/语音任一），无则返回 null。
     */
    private String resolveMessageFileUrl(IMMessage message) {
        if (StringUtils.isBlank(message.getContentJson())) {
            return null;
        }
        Map<String, Object> content;
        try {
            content = JacksonUtil.toObject(message.getContentJson(), Map.class);
        } catch (RuntimeException e) {
            logger.warn("解析消息内容失败，跳过文件删除: 消息={}", message.getMessageId(), e);
            return null;
        }
        if (content == null) {
            return null;
        }
        for (String key : List.of("imageUrl", "fileUrl", "videoUrl", "audioUrl")) {
            Object value = content.get(key);
            if (value instanceof String url && StringUtils.isNotBlank(url)) {
                return url;
            }
        }
        return null;
    }

    /**
     * 向对端或群成员推送撤回通知帧，发送方自身由 REST 响应更新本地状态。
     */
    private void dispatchRecallNotice(IMMessage message, String operatorId) {
        ChatMessage.MsgBody.Builder builder = ChatMessage.MsgBody.newBuilder()
                .setMessageId(StringUtil.uuid32())
                .setMessageType(ChatMessage.MessageType.RECALL)
                .setTimestamp(Instant.now().toEpochMilli())
                .setIsGroup(Boolean.TRUE.equals(message.getIsGroup()))
                .setSender(ChatMessage.User.newBuilder().setUserId(operatorId).build())
                .setRecallContent(ChatMessage.RecallContent.newBuilder()
                        .setRecallMessageId(message.getMessageId())
                        .setOperatorId(operatorId)
                        .build());
        if (Boolean.TRUE.equals(message.getIsGroup())) {
            builder.setGroupChatInfo(ChatMessage.GroupChatInfo.newBuilder()
                    .setChatId(StringUtils.defaultString(message.getChatId()))
                    .setGroupId(StringUtils.defaultString(message.getGroupId()))
                    .build());
        } else {
            builder.setSingleChatInfo(ChatMessage.SingleChatInfo.newBuilder()
                    .setChatId(StringUtils.defaultString(message.getChatId()))
                    .setUser1Id(operatorId)
                    .setUser2Id(StringUtils.defaultString(message.getTargetUserId()))
                    .build());
        }
        chatDispatchService.dispatch(builder.build());
    }

    private boolean isUserOnline(String userId) {
        return !userRouteService.getUserInstances(userId).isEmpty();
    }

    private int normalizeLimit(Integer limit) {
        if (limit == null) {
            return 20;
        }
        if (limit < 1 || limit > 100) {
            throw new ApplicationException("分页条数必须在 1 到 100 之间");
        }
        return limit;
    }

    private record ChatAccess(String chatId, ImSingleChat singleChat) {
    }

    private ImSingleChat accessibleSingleChat(String chatId, String currentUserId) {
        return imSingleChatService.getOne(
                new LambdaQueryWrapper<ImSingleChat>()
                        .eq(ImSingleChat::getChatId, chatId)
                        .eq(ImSingleChat::getIsDeleted, false)
                        .and(w -> w.eq(ImSingleChat::getUser1Id, currentUserId)
                                .or()
                                .eq(ImSingleChat::getUser2Id, currentUserId))
                        .last("limit 1")
        );
    }

    private ChatAccess validateChatAccess(String chatId, String currentUserId) {
        ImSingleChat singleChat = accessibleSingleChat(chatId, currentUserId);
        if (singleChat != null) {
            return new ChatAccess(singleChat.getChatId(), singleChat);
        }

        ImGroupChat groupChat = imGroupChatService.getOne(
                new LambdaQueryWrapper<ImGroupChat>()
                        .eq(ImGroupChat::getChatId, chatId)
                        .eq(ImGroupChat::getIsDeleted, false)
                        .last("limit 1")
        );
        if (groupChat == null) {
            throw new ApplicationException("未找到对应会话");
        }

        long memberCount = imGroupMemberService.count(
                new LambdaQueryWrapper<ImGroupMember>()
                        .eq(ImGroupMember::getGroupId, groupChat.getId())
                        .eq(ImGroupMember::getUserId, currentUserId)
                        .eq(ImGroupMember::getIsDeleted, false)
        );
        if (memberCount <= 0) {
            throw new ApplicationException("无权访问该会话");
        }
        return new ChatAccess(groupChat.getChatId(), null);
    }

    private ChatHistoryVO toHistoryVO(IMMessage message,
                                      String currentUserId,
                                      Set<String> peerReadIds,
                                      Set<String> currentUserReadIds,
                                      Map<String, IMMessage> replySources) {
        ChatHistoryVO vo = historyAssembler.toRecord(message);
        vo.setReplyMessageId(message.getReplyMessageId());
        vo.setForwardMessageId(message.getForwardMessageId());
        if (!vo.getRecalled() && StringUtils.isNotBlank(message.getReplyMessageId())) {
            vo.setReplySummary(replySummary(message, replySources.get(message.getReplyMessageId())));
        }

        if (StringUtils.equals(message.getSenderId(), currentUserId)) {
            vo.setClientMessageId(message.getClientMessageId());
            vo.setDelivered(Boolean.FALSE.equals(message.getIsGroup()) && !vo.getRecalled() && message.getDelivery() != null);
            vo.setRead(Boolean.TRUE.equals(message.getIsGroup()) ? Boolean.FALSE : peerReadIds.contains(message.getMessageId()));
        } else {
            vo.setRead(currentUserReadIds.contains(message.getMessageId()));
        }
        return vo;
    }

    private Map<String, Object> replySummary(IMMessage message, IMMessage source) {
        // 调用方已验证当前会话权限，不能用引用 ID 获取其他会话内容。
        if (source == null || !StringUtils.equals(message.getChatId(), source.getChatId())) return null;
        Map<String, Object> summary = new java.util.LinkedHashMap<>();
        summary.put("messageId", source.getMessageId());
        boolean recalled = Boolean.TRUE.equals(source.getRecalled());
        summary.put("recalled", recalled);
        if (!recalled) {
            summary.put("senderId", source.getSenderId());
            summary.put("senderName", source.getSenderName());
            summary.put("messageType", source.getMessageType());
            summary.put("messageText", source.getMessageText());
        }
        return summary;
    }

    private void fillChatSummaries(List<ChatInfoVO> chats, String currentUserId) {
        if (chats.isEmpty()) {
            return;
        }
        List<String> chatIds = chats.stream()
                .map(ChatInfoVO::getChatId)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .toList();
        Map<String, IMMessage> latestMessages = imMessageRepository.findLatestByChatIds(chatIds);
        Map<String, Integer> unreadCounts = countUnreadMessages(chatIds, currentUserId);
        for (ChatInfoVO chat : chats) {
            IMMessage latest = latestMessages.get(chat.getChatId());
            if (latest != null) {
                applyLastMessage(chat, latest);
            }
            chat.setUnreadCount(unreadCounts.getOrDefault(chat.getChatId(), 0));
        }
    }

    private void fillUnreadMentions(List<ChatInfoVO> chats, String currentUserId) {
        List<ChatInfoVO> groupChats = chats.stream()
                .filter(chat -> "group".equals(chat.getChatType()) && StringUtils.isNotBlank(chat.getChatId()))
                .toList();
        if (groupChats.isEmpty()) {
            return;
        }
        Map<String, List<String>> candidates = imMessageRepository.findMentionMessageIdsByChatIds(
                groupChats.stream().map(ChatInfoVO::getChatId).toList(), currentUserId);
        List<String> mentionIds = candidates.values().stream().flatMap(List::stream).toList();
        Set<String> readIds = new java.util.HashSet<>();
        for (int start = 0; start < mentionIds.size(); start += readBatchSize) {
            readIds.addAll(imReadStatusRepository.findReadMessageIds(currentUserId,
                    mentionIds.subList(start, Math.min(start + readBatchSize, mentionIds.size()))));
        }
        for (ChatInfoVO groupChat : groupChats) {
            groupChat.setUnreadMentionMessageIds(candidates.getOrDefault(groupChat.getChatId(), List.of()).stream()
                    .filter(messageId -> !readIds.contains(messageId))
                    .toList());
        }
    }

    private void applyLastMessage(ChatInfoVO vo, IMMessage latest) {
        vo.setLastChatSeq(Long.toString(latest.getChatSeq()));
        vo.setLastMessageType(Boolean.TRUE.equals(latest.getRecalled()) ? "RECALL" : latest.getMessageType());
        vo.setLastMessageTime(latest.getServerTime() != null ? latest.getServerTime() : latest.getClientTime());
        vo.setLastMessage(resolveLastMessage(latest));
    }

    private Map<String, Integer> countUnreadMessages(List<String> chatIds, String currentUserId) {
        Map<String, Integer> counts = new java.util.HashMap<>();
        for (String chatId : chatIds) {
            imMessageRepository.forEachOtherUserMessageIdBatch(chatId, currentUserId, null, readBatchSize, batch -> {
                Set<String> read = imReadStatusRepository.findReadMessageIds(currentUserId, batch);
                int unread = (int) batch.stream().filter(id -> !read.contains(id)).count();
                counts.merge(chatId, unread, Integer::sum);
            });
        }
        return counts;
    }

    private String resolvePeerUserId(ImSingleChat singleChat, String currentUserId) {
        return StringUtils.equals(singleChat.getUser1Id(), currentUserId)
                ? singleChat.getUser2Id()
                : singleChat.getUser1Id();
    }

    private String resolveLastMessage(IMMessage latest) {
        if (Boolean.TRUE.equals(latest.getRecalled())) {
            return "[消息已撤回]";
        }
        if (StringUtils.isNotBlank(latest.getMessageText())) {
            return latest.getMessageText();
        }
        return switch (StringUtils.defaultString(latest.getMessageType()).toUpperCase()) {
            case "IMAGE" -> "[图片]";
            case "TEXT_AND_IMAGE" -> "[图文]";
            case "FILE" -> "[文件]";
            case "VIDEO" -> "[视频]";
            case "AUDIO" -> "[语音]";
            default -> "[消息]";
        };
    }
}
