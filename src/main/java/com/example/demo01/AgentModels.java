package com.example.demo01;

import java.util.List;

public class AgentModels {
    public enum ToolStatus {
        SUCCESS,
        ERROR,      // 工具执行异常（触发自愈）
        TIMEOUT     // Day 4 补齐超时控制时使用
    }

    public enum TerminateReason {
        COMPLETED,          // 正常得出最终答案
        MAX_STEPS_EXCEEDED  // 触发最大步数熔断
    }

    /** 单次工具调用的执行记录 */
    public record ToolExecution(
            String toolCallId,
            String toolName,
            String arguments,
            String observation,
            ToolStatus status,
            long latencyMs
    ) {}

    /** ReAct 的单步轨迹：Thought -> Action(s) -> Observation(s) */
    public record ReActStep(
            int step,
            String thought,
            List<ToolExecution> executions,
            long stepLatencyMs
    ) {}

    /** Agent 最终返回结果（答案 + 完整轨迹） */
    public record AgentResult(
            String finalAnswer,
            TerminateReason terminateReason,
            int totalSteps,
            long totalLatencyMs,
            List<ReActStep> trace
    ) {}
}
