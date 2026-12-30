package com.example.demo01; // 替换成你的包名

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.Map;

public class ChatModels {

    // ==================== 请求模型 ====================

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChatRequest(
            String model,
            List<Message> messages,
            List<ToolDefinition> tools,
            @JsonProperty("tool_choice") String toolChoice, // 默认 null 或 "auto"
            Boolean stream
    ) {
        // 兼容普通对话的便捷构造
        public static ChatRequest of(String model, List<Message> messages) {
            return new ChatRequest(model, messages, null, null, false);
        }

        // 带工具调用的便捷构造
        public static ChatRequest withTools(String model, List<Message> messages, List<ToolDefinition> tools) {
            return new ChatRequest(model, messages, tools, "auto", false);
        }
    }

    // 工具定义（发给模型看）
    public record ToolDefinition(
            String type, // 固定为 "function"
            FunctionDefinition function
    ) {
        public static ToolDefinition function(String name, String description, Map<String, Object> parameters) {
            return new ToolDefinition("function", new FunctionDefinition(name, description, parameters));
        }
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record FunctionDefinition(
            String name,
            String description,
            Map<String, Object> parameters // 标准 JSON Schema 结构
    ) {}

    // ==================== 通用消息模型 ====================

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            String role,
            String content,
            @JsonProperty("tool_calls") List<ToolCall> toolCalls,
            @JsonProperty("tool_call_id") String toolCallId
    ) {
        public static Message system(String content) {
            return new Message("system", content, null, null);
        }

        public static Message user(String content) {
            return new Message("user", content, null, null);
        }

        public static Message assistant(String content) {
            return new Message("assistant", content, null, null);
        }

        // 执行完本地 Java 方法后，用这个方法封装结果塞回 messages
        public static Message tool(String toolCallId, String content) {
            return new Message("tool", content, null, toolCallId);
        }
    }

    // ==================== 响应模型 ====================

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChatResponse(
            String id,
            List<Choice> choices
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Choice(
            int index,
            Message message,
            @JsonProperty("finish_reason") String finishReason // "stop" 或 "tool_calls"
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolCall(
            String id,
            String type, // "function"
            FunctionCall function
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FunctionCall(
            String name,
            String arguments // 注意：协议中这里是 JSON 字符串，不是对象
    ) {}
}