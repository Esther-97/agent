package com.example.demo01;

import dev.langchain4j.model.chat.ChatModel;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

@Service
public class LongTermMemoryService {
    private static final Logger log = LoggerFactory.getLogger(LongTermMemoryService.class);

    public record FactItem(String key, String value) {}

    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;

    // userId -> (factKey -> factValue)，后续可无缝替换为 MongoDB / MySQL
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, String>> profileStore = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    public LongTermMemoryService(ChatModel chatModel, ObjectMapper objectMapper) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
    }

    /**
     * 读路径：获取用户长期画像文本，用于注入 SystemMessage
     */
    public String getUserProfile(String userId) {
        Map<String, String> facts = profileStore.get(userId);
        if (facts == null || facts.isEmpty()) {
            return "无";
        }
        return facts.entrySet().stream()
                .map(e -> "- " + e.getKey() + ": " + e.getValue())
                .collect(Collectors.joining("\n"));
    }

    public Map<String, String> getRawFacts(String userId) {
        return profileStore.getOrDefault(userId, new ConcurrentHashMap<>());
    }

    /**
     * 写路径：对话结束后异步抽取长期事实
     */
    public void extractAsync(String userId, String userMessage, String assistantReply) {
        executor.submit(() -> {
            try {
                String existingProfile = getUserProfile(userId);
                String prompt = buildExtractPrompt(existingProfile, userMessage, assistantReply);
                String rawJson = chatModel.chat(prompt);

                String cleaned = stripMarkdownFence(rawJson);
                List<FactItem> extracted = objectMapper.readValue(cleaned, new TypeReference<>() {});

                if (extracted.isEmpty()) {
                    return;
                }

                ConcurrentHashMap<String, String> userFacts =
                        profileStore.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());

                for (FactItem item : extracted) {
                    if (item.key() != null && !item.key().isBlank()
                            && item.value() != null && !item.value().isBlank()) {
                        String oldVal = userFacts.put(item.key().trim(), item.value().trim());
                        log.info("[LongTermMemory] userId={} 更新事实: {} = {} (旧值: {})",
                                userId, item.key(), item.value(), oldVal);
                    }
                }
            } catch (Exception e) {
                log.error("[LongTermMemory] userId={} 事实抽取失败", userId, e);
            }
        });
    }

    private String buildExtractPrompt(String existingProfile, String userMessage, String assistantReply) {
        return """
                你是一个用户长期记忆抽取器。请从下面这轮对话中，提取值得跨会话长期记住的用户事实（如姓名、职业、回复风格偏好、长期关注领域）。
                
                严格规则：
                1. 只提取用户明确陈述的长期事实；临时查询（如查某个订单号）、寒暄、假设或玩笑一律忽略。
                2. 如果新事实与【已有画像】中的某项冲突，请复用相同的英文 snake_case key 以覆盖旧值。
                3. 只输出纯 JSON 数组，不要任何解释文字或 Markdown 标记。若无值得记录的事实，直接输出 []。
                
                输出格式示例：
                [{"key": "user_name", "value": "Eric"}, {"key": "reply_style", "value": "简短直接"}]
                
                【已有画像】：
                %s
                
                【本轮对话】：
                用户: %s
                助手: %s
                """.formatted(existingProfile, userMessage, assistantReply);
    }

    private String stripMarkdownFence(String text) {
        if (text == null) return "[]";
        String s = text.trim();
        if (s.startsWith("```")) {
            s = s.replaceFirst("^```(?:json)?\\s*", "");
            s = s.replaceFirst("\\s*```$", "");
        }
        return s.trim();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }
}
