package com.example.demo01;

import dev.langchain4j.data.message.*;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class AsyncSummaryService {
    private static final Logger log = LoggerFactory.getLogger(AsyncSummaryService.class);

    // 触发压缩的阈值（本地测试设 6，生产可设为 12~16）
    private static final int TRIGGER_THRESHOLD = 6;
    // 每次压缩后至少保留最近几条原始消息
    private static final int KEEP_RECENT_COUNT = 2;

    private final ChatModel chatModel;
    private final ChatMemoryStore memoryStore;

    // 内存存储各会话的滚动摘要（后续可无缝替换为 Redis）
    private final ConcurrentHashMap<String, String> summaryStore = new ConcurrentHashMap<>();
    // 防并发竞态锁：避免同一 sessionId 同时跑多个摘要任务
    private final ConcurrentHashMap<String, AtomicBoolean> summarizingFlags = new ConcurrentHashMap<>();

    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    public AsyncSummaryService(ChatModel chatModel, ChatMemoryStore memoryStore) {
        this.chatModel = chatModel;
        this.memoryStore = memoryStore;
    }

    public String getSummary(String sessionId) {
        return summaryStore.getOrDefault(sessionId, "无");
    }

    /**
     * 主对话结束后调用：非阻塞触发异步压缩
     */
    public void triggerIfNeeded(String sessionId) {
        List<ChatMessage> messages = memoryStore.getMessages(sessionId);
        // 排除 SystemMessage 后计算实际对话消息数
        long nonSystemCount = messages.stream().filter(m -> !(m instanceof SystemMessage)).count();
        if (nonSystemCount < TRIGGER_THRESHOLD) {
            return;
        }

        AtomicBoolean flag = summarizingFlags.computeIfAbsent(sessionId, k -> new AtomicBoolean(false));
        if (!flag.compareAndSet(false, true)) {
            return; // 已有压缩任务在执行，直接跳过
        }

        executor.submit(() -> {
            try {
                compress(sessionId);
            } catch (Exception e) {
                log.error("[Summary] sessionId={} 异步压缩失败", sessionId, e);
            } finally {
                flag.set(false);
            }
        });
    }

    private void compress(String sessionId) {
        List<ChatMessage> snapshot = memoryStore.getMessages(sessionId);
        List<ChatMessage> nonSystem = snapshot.stream()
                .filter(m -> !(m instanceof SystemMessage))
                .toList();

        if (nonSystem.size() <= KEEP_RECENT_COUNT) {
            return;
        }

        // 计算切分点：把较早的消息拿去压缩，保留最近 KEEP_RECENT_COUNT 条
        int splitIndex = nonSystem.size() - KEEP_RECENT_COUNT;

        // 关键保护：如果切分点正好落在 ToolExecutionResultMessage 上，往前移，避免拆散 ToolCall 与 ToolResult
        while (splitIndex > 0 && nonSystem.get(splitIndex) instanceof ToolExecutionResultMessage) {
            splitIndex--;
        }
        if (splitIndex == 0) {
            return;
        }

        List<ChatMessage> toSummarize = nonSystem.subList(0, splitIndex);
        String oldSummary = summaryStore.getOrDefault(sessionId, "无");

        // 调用 LLM 生成增量滚动摘要
        String prompt = buildSummaryPrompt(oldSummary, toSummarize);
        String newSummary = chatModel.chat(prompt);
        summaryStore.put(sessionId, newSummary);

        // 安全裁剪：重新读取最新消息列表，只移除刚才已压缩的 splitIndex 条非系统消息，保留期间新来的消息
        List<ChatMessage> latest = memoryStore.getMessages(sessionId);
        List<ChatMessage> updated = new ArrayList<>();
        int removed = 0;
        for (ChatMessage msg : latest) {
            if (msg instanceof SystemMessage) {
                updated.add(msg);
            } else if (removed < splitIndex) {
                removed++;
            } else {
                updated.add(msg);
            }
        }
        memoryStore.updateMessages(sessionId, updated);
        log.info("[Summary] sessionId={} 压缩完成，裁剪 {} 条旧消息，新摘要：{}", sessionId, removed, newSummary);
    }

    private String buildSummaryPrompt(String oldSummary, List<ChatMessage> messages) {
        StringBuilder sb = new StringBuilder();
        sb.append("请将【已有摘要】与【新增对话】合并为一段简洁的中文滚动摘要（不超过200字）。\n")
                .append("要求：保留用户的核心意图、关键实体（如订单号、金额、偏好）和已确认的结论，忽略寒暄。\n\n")
                .append("【已有摘要】：\n").append(oldSummary).append("\n\n")
                .append("【新增对话】：\n");

        for (ChatMessage msg : messages) {
            if (msg instanceof UserMessage u) {
                sb.append("用户: ").append(u.singleText()).append("\n");
            } else if (msg instanceof AiMessage a && a.text() != null) {
                sb.append("助手: ").append(a.text()).append("\n");
            } else if (msg instanceof ToolExecutionResultMessage t) {
                sb.append("工具(").append(t.toolName()).append("): ").append(t.text()).append("\n");
            }
        }
        return sb.toString();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdown();
    }
}
