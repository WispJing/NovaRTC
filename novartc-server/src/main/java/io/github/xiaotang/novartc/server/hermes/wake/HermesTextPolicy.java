package io.github.xiaotang.novartc.server.hermes.wake;

import io.github.xiaotang.novartc.server.hermes.config.HermesProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 便宜的候选筛选及最小数据防护，不替代专门的内容审核服务。
 */
@Component
@RequiredArgsConstructor
public class HermesTextPolicy {
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(sk-[a-z0-9_-]{12,}|bearer\\s+[a-z0-9._-]{12,}|(?:api[_-]?key|password|密码|密钥)\\s*[:=：]\\s*\\S+)");
    private static final Pattern PRIVATE = Pattern.compile("(?:1[3-9]\\d{9}|[\\w.+-]+@[\\w.-]+\\.[a-zA-Z]{2,}|\\d{17}[\\dXx])");
    private static final Pattern QUESTION = Pattern.compile(".*[?？].*|.*(怎么|为什么|谁知道|请问|查一下|帮我查|最新|你觉得|好难过|怎么办|推荐).*", Pattern.DOTALL);
    private final HermesProperties properties;

    public boolean directlyAddressed(String text) {
        List<String> names = new ArrayList<>(properties.getAliases());
        names.add(properties.getName());
        for (String name : names) {
            if (name == null || name.isBlank()) continue;
            // 不将“超级HermesPlus”里的子串当作点名。中文昵称允许后接“你/在吗”等自然称呼。
            String suffix = "(?=$|[\\s,，。:：!！?？]|你|在吗|帮|请|能|怎么看|觉得)";
            if (Pattern.compile("(?iu)(?:^|[\\s@,，。:：])" + Pattern.quote(name) + suffix).matcher(text).find())
                return true;
        }
        return false;
    }

    public boolean candidate(String text, HermesProperties.GroupPolicy policy) {
        if (text == null || text.strip().length() < 3) return false;
        return QUESTION.matcher(text).matches() || policy.getKeywords().stream()
                .filter(k -> k != null && !k.isBlank()).anyMatch(text::contains);
    }

    public boolean quiet(HermesProperties.GroupPolicy policy) {
        if (policy.getQuietStart() == null || policy.getQuietEnd() == null) return false;
        LocalTime now = ZonedDateTime.now(ZoneId.of(policy.getTimeZone())).toLocalTime();
        LocalTime start = policy.getQuietStart();
        LocalTime end = policy.getQuietEnd();
        return start.equals(end) || (start.isBefore(end)
                ? !now.isBefore(start) && now.isBefore(end) : !now.isBefore(start) || now.isBefore(end));
    }

    public boolean sensitive(String text) {
        return text == null || SECRET.matcher(text).find() || PRIVATE.matcher(text).find();
    }

    public String redact(String text) {
        if (text == null) return "";
        return PRIVATE.matcher(SECRET.matcher(text).replaceAll("[凭证已移除]")).replaceAll("[个人信息已移除]");
    }

    public boolean safeReply(String text) {
        if (text == null || text.isBlank() || text.length() > properties.getRuntime().getMaxReplyChars()) return false;
        if (SECRET.matcher(text).find() || text.contains("<think>") || text.stripLeading().startsWith("{"))
            return false;
        String lower = text.toLowerCase(Locale.ROOT);
        return properties.getBlockedTerms().stream().filter(s -> s != null && !s.isBlank())
                .noneMatch(s -> lower.contains(s.toLowerCase(Locale.ROOT)));
    }

    public boolean memoryCandidate(String text) {
        if (text == null || text.length() < 3 || text.length() > 1500 || sensitive(text)) return false;
        if (text.contains("?") || text.contains("？") || text.contains("他说") || text.contains("她说")
                || text.contains("假如") || text.contains("开玩笑") || text.contains("http")) return false;
        // 保守的明确事实入口：其余聊天依然可用于短期上下文，但不自动长期记录。
        return text.matches("(?s).*(我喜欢|我不喜欢|我不喝|我不吃|我的偏好|我习惯|我希望|请记住|记住我|本群约定|群里约定|我叫|我的名字是|我的名字叫|我名叫|叫我).*");
    }

    /**
     * 只识别清晰分隔的“名字是谁”，不以模型生成的身份作为检索条件。
     */
    public String askedName(String text) {
        if (text == null) return "";
        var match = Pattern.compile("(?:^|[\\s,，:：])([\\p{IsHan}a-zA-Z0-9_]{1,20})是谁(?:[?？。！!]|$)").matcher(text.strip());
        return match.find() ? match.group(1) : "";
    }

    /**
     * 自我身份和偏好询问按当前发言者检索，避免被同群其他人的搜索结果挤掉。
     */
    public boolean ownProfileQuestion(String text) {
        if (text == null) return false;
        return ownNameQuestion(text) || text.matches("(?s).*(我是谁|我喜欢什么|我不喜欢什么|我的喜好|我的偏好|我爱吃什么|我不吃什么|我爱喝什么|我不喝什么).*");
    }

    /**
     * 自己的姓名询问需要按发言者列举，而非依赖语义搜索命中。
     */
    public boolean ownNameQuestion(String text) {
        if (text == null) return false;
        return text.matches("(?s).*(我叫什么|我的名字|我的姓名|我名字|我姓名|记得我叫|记得我的名字|知道我叫).*")
                && text.matches("(?s).*(什么|多少|谁|吗|么|记得|知道|[?？]).*");
    }
}
