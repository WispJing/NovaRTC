package io.github.xiaotang.novartc.server.social;

import io.github.xiaotang.novartc.common.exception.ApplicationException;
import io.github.xiaotang.novartc.common.util.StringUtil;
import io.github.xiaotang.novartc.server.mapper.SocialModerationMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static io.github.xiaotang.novartc.server.social.constants.SocialModerationConstants.*;
import static io.github.xiaotang.novartc.server.social.constants.SocialValues.*;

/**
 * 发布服务依赖的最小风控入口；不依赖媒体、分发或可见性服务。
 */
@Service
public class SocialModeration {
    private final SocialModerationMapper moderationMapper;
    private final List<String> terms;

    public SocialModeration(SocialModerationMapper moderationMapper, @Value(TERMS) String terms) {
        this.moderationMapper = moderationMapper;
        this.terms = Arrays.stream(terms.split(SEPARATOR)).map(SocialModeration::normalize)
                .filter(term -> !term.isBlank()).distinct().toList();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll(IGNORED_SPACES, EMPTY);
    }

    /**
     * 只检查动态禁发，不影响 IM 私聊及作者复核。
     */
    public void requireAllowed(String userId) {
        if (moderationMapper.restricted(userId)) {
            throw new ApplicationException(RESTRICTION_MESSAGE);
        }
    }

    /**
     * 命中风险词只送审，不直接判定违规。
     */
    public boolean needsReview(String body) {
        if (body == null || body.isBlank()) return false;
        String normalized = normalize(body);
        return terms.stream().anyMatch(normalized::contains);
    }

    /**
     * 在发布事务内创建待审工单，工单失败时发布一起回滚。
     */
    public void queue(String targetType, String targetId, String authorId) {
        if ((!POST.equals(targetType) && !COMMENT.equals(targetType))
                || moderationMapper.queue(StringUtil.uuid32(), targetType, targetId, authorId, REVIEW, PENDING_MESSAGE) != 1) {
            throw new ApplicationException(INVALID_TARGET);
        }
    }
}
