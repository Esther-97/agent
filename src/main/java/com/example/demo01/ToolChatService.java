package com.example.demo01; // 替换成你的包名

import com.example.demo01.LlmClient;
import com.example.demo01.ChatModels.ChatResponse;
import com.example.demo01.ChatModels.Message;
import com.example.demo01.ChatModels.ToolCall;
import com.example.demo01.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class ToolChatService {

    private static final Logger log = LoggerFactory.getLogger(ToolChatService.class);
    private static final int MAX_STEPS = 5;

    private final LlmClient llmClient;
    private final ToolRegistry toolRegistry;

    public ToolChatService(LlmClient llmClient, ToolRegistry toolRegistry) {
        this.llmClient = llmClient;
        this.toolRegistry = toolRegistry;
    }

    public String chat(String userPrompt) {
        List<Message> messages = new ArrayList<>();
        messages.add(Message.system("你是一个严谨的智能助手。涉及订单查询、复利计算、实时天气时，必须调用提供的工具获取准确结果，不要凭空编造。"));
        messages.add(Message.user(userPrompt));

        for (int step = 1; step <= MAX_STEPS; step++) {
            long start = System.currentTimeMillis();
            ChatResponse response = llmClient.chatWithTools(messages, toolRegistry.getDefinitions());
            long cost = System.currentTimeMillis() - start;

            if (response == null || response.choices() == null || response.choices().isEmpty()) {
                throw new IllegalStateException("模型返回为空");
            }

            var choice = response.choices().get(0);
            Message assistantMsg = choice.message();
            log.info("[Step {}] LLM 响应耗时 {}ms | finish_reason={}", step, cost, choice.finishReason());

            // 1. 必须先把 assistant 消息原样加入历史上下文
            messages.add(assistantMsg);

            // 2. 没有 tool_calls，说明已经得到最终回答
            if (assistantMsg.toolCalls() == null || assistantMsg.toolCalls().isEmpty()) {
                return assistantMsg.content();
            }

            // 3. 遍历执行本轮所有 tool_calls（支持单轮并行触发多个工具）
            for (ToolCall call : assistantMsg.toolCalls()) {
                String toolName = call.function().name();
                String argsJson = call.function().arguments();
                log.info("  -> 触发工具: {} | 入参: {}", toolName, argsJson);

                String toolResult = toolRegistry.execute(toolName, argsJson);
                log.info("  <- 工具返回: {}", toolResult);

                // 4. 封装为 role: "tool" 并关联 tool_call_id 塞回 messages
                messages.add(Message.tool(call.id(), toolResult));
            }
        }

        return "抱歉，工具调用轮次超过上限（" + MAX_STEPS + " 轮），请简化问题后重试。";
    }
}