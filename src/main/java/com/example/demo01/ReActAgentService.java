package com.example.demo01;

import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import com.example.demo01.LlmClient;
import com.example.demo01.AgentModels.*;
import com.example.demo01.ChatModels.Message;
import com.example.demo01.ChatModels.ToolCall;
import com.example.demo01.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.*;

@Service
public class ReActAgentService {
    private static final Logger log = LoggerFactory.getLogger(ReActAgentService.class);

    private static final int DEFAULT_MAX_STEPS = 6;
    private static final long DEFAULT_TOOL_TIMEOUT_MS = 3_000L; // 单次工具调用超时：3秒
    private static final int MAX_DUPLICATE_CALLS = 2;           // 相同参数最多允许调 2 次

    private static final String REACT_SYSTEM_PROMPT = """
            你是一个严谨的智能助手，遵循 ReAct（Thought -> Action -> Observation）范式解决问题。
            规则：
            1. 每次调用工具前，先在回复文本中简短写明你的思考过程（Thought）：当前已知什么、还缺什么、为什么要调这个工具。
            2. 如果工具返回 [TOOL_ERROR] 或 [TOOL_TIMEOUT]，请分析原因，修正参数、换工具重试，或基于已有信息直接回答。
            3. 如果系统提示 [LOOP_DETECTED]，严禁再用相同参数重试，必须切换策略或直接总结。
            4. 当收集到足够信息后，直接给出清晰、准确的最终回答，不再调用工具。
            """;

    private final LlmClient llmClient;
    private final ToolRegistry toolRegistry;

    // 独立工具执行线程池，避免拖垮 WebFlux 的 boundedElastic 线程
    private final ExecutorService toolExecutor = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "react-tool-exec");
        t.setDaemon(true);
        return t;
    });


    public ReActAgentService(LlmClient llmClient, ToolRegistry toolRegistry) {
        this.llmClient = llmClient;
        this.toolRegistry = toolRegistry;
    }

    @PreDestroy
    public void shutdown() {
        toolExecutor.shutdownNow();
    }

    public AgentResult run(String userQuery) {
        return run(userQuery, DEFAULT_MAX_STEPS);
    }

    public AgentResult run(String userQuery, int maxSteps) {
        long startTotal = System.currentTimeMillis();

        List<Message> messages = new ArrayList<>();
        messages.add(Message.system(REACT_SYSTEM_PROMPT));
        messages.add(Message.user(userQuery));

        List<ReActStep> trace = new ArrayList<>();
        Map<String, Integer> callSignatureCounts = new HashMap<>(); // 重复调用计数器
        int step = 0;

        while (step < maxSteps) {
            step++;
            long stepStart = System.currentTimeMillis();

            ChatModels.ChatResponse response = llmClient.chatWithTools(messages, toolRegistry.getDefinitions());
            if (response == null || response.choices() == null || response.choices().isEmpty()
                    || response.choices().get(0).message() == null) {
                throw new IllegalStateException("LLM 返回为空，step=" + step);
            }

            Message assistantMsg = response.choices().get(0).message();
            messages.add(assistantMsg);

            String thought = assistantMsg.content() != null ? assistantMsg.content().trim() : "";
            List<ToolCall> toolCalls = assistantMsg.toolCalls();

            if (toolCalls == null || toolCalls.isEmpty()) {
                long stepLatency = System.currentTimeMillis() - stepStart;
                trace.add(new ReActStep(step, thought, List.of(), stepLatency));
                return new AgentResult(
                        thought,
                        TerminateReason.COMPLETED,
                        step,
                        System.currentTimeMillis() - startTotal,
                        trace
                );
            }

            List<ToolExecution> executions = new ArrayList<>();
            for (ToolCall call : toolCalls) {
                // 1. 重复调用检测（指纹 = 工具名 + 去空白后的参数）
                String signature = call.function().name() + "|"
                        + (call.function().arguments() == null ? "" : call.function().arguments().replaceAll("\\s+", ""));
                int count = callSignatureCounts.merge(signature, 1, Integer::sum);

                ToolExecution exec;
                if (count > MAX_DUPLICATE_CALLS) {
                    String loopObs = "[LOOP_DETECTED] 你已经用完全相同的参数调用 " + call.function().name()
                            + " 超过 " + MAX_DUPLICATE_CALLS + " 次，已被系统拦截。请更换参数、换用其他工具，或直接基于已有信息总结回答。";
                    log.warn("Duplicate tool call blocked: {}", signature);
                    exec = new ToolExecution(
                            call.id(), call.function().name(), call.function().arguments(),
                            loopObs, ToolStatus.ERROR, 0L
                    );
                } else {
                    // 2. 带超时控制 + 异常自愈的安全执行
                    exec = executeWithTimeout(call, DEFAULT_TOOL_TIMEOUT_MS);
                }

                executions.add(exec);
                messages.add(Message.tool(call.id(), exec.observation()));
            }

            long stepLatency = System.currentTimeMillis() - stepStart;
            trace.add(new ReActStep(step, thought, executions, stepLatency));
            log.info("[ReAct Step {}] thought={}, tools={}, cost={}ms",
                    step, thought, executions.size(), stepLatency);
        }

        // 3. 触发最大步数熔断：强制优雅收敛
        String fallbackAnswer = forceSummarize(messages);
        return new AgentResult(
                fallbackAnswer,
                TerminateReason.MAX_STEPS_EXCEEDED,
                step,
                System.currentTimeMillis() - startTotal,
                trace
        );
    }

    /**
     * 单步工具超时控制 + 异常捕获
     */
    private ToolExecution executeWithTimeout(ToolCall call, long timeoutMs) {
        String toolName = call.function().name();
        String args = call.function().arguments();
        long toolStart = System.currentTimeMillis();

        Future<String> future = toolExecutor.submit(() -> toolRegistry.execute(toolName, args));
        try {
            String result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            return new ToolExecution(
                    call.id(), toolName, args, result,
                    ToolStatus.SUCCESS,
                    System.currentTimeMillis() - toolStart
            );
        } catch (TimeoutException e) {
            future.cancel(true); // 关键：中断正在 sleep 或阻塞 I/O 的工具线程
            String timeoutObs = "[TOOL_TIMEOUT] 工具 " + toolName + " 执行超过 " + timeoutMs
                    + "ms 已超时取消。请尝试其他方式或直接向用户说明该数据暂时无法获取。";
            log.warn("Tool [{}] timed out after {}ms", toolName, timeoutMs);
            return new ToolExecution(
                    call.id(), toolName, args, timeoutObs,
                    ToolStatus.TIMEOUT,
                    System.currentTimeMillis() - toolStart
            );
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String msg = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
            String errorObs = (cause instanceof IllegalArgumentException)
                    ? "[TOOL_ERROR] 参数无效: " + msg + "。请检查参数格式后重试。"
                    : "[TOOL_ERROR] 工具执行失败: " + msg + "。请尝试更换参数或采用其他方式回答。";
            log.warn("Tool [{}] failed: {}", toolName, msg);
            return new ToolExecution(
                    call.id(), toolName, args, errorObs,
                    ToolStatus.ERROR,
                    System.currentTimeMillis() - toolStart
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return new ToolExecution(
                    call.id(), toolName, args, "[TOOL_ERROR] 工具执行被中断。",
                    ToolStatus.ERROR,
                    System.currentTimeMillis() - toolStart
            );
        }
    }

    /**
     * 达到最大步数后的优雅收敛：不再提供 tools，强迫模型基于已有上下文总结
     */
    private String forceSummarize(List<Message> messages) {
        messages.add(Message.user(
                "你已达到最大推理步数限制，不能再调用任何工具。请直接基于以上已经获取到的信息，向用户给出尽可能完整、诚实的最终回答；如果信息不足，明确说明缺少哪部分。"
        ));
        try {
            // 传入 null 或空列表，确保请求体中不带 tools（需确认 LlmClient 对 null/empty tools 的序列化处理）
            ChatModels.ChatResponse resp = llmClient.chatWithTools(messages, null);
            if (resp != null && resp.choices() != null && !resp.choices().isEmpty()
                    && resp.choices().get(0).message() != null
                    && resp.choices().get(0).message().content() != null) {
                return resp.choices().get(0).message().content().trim();
            }
        } catch (Exception e) {
            log.error("Force summarize failed", e);
        }
        return "已达到最大推理步数限制，且最终汇总失败，请查看执行轨迹。";
    }

    /**
     * 工具安全执行器：拦截所有异常，转为模型可理解的报错信息
     */
    private ToolExecution executeSafely(ToolCall call) {
        String toolName = call.function().name();
        String args = call.function().arguments();
        long toolStart = System.currentTimeMillis();

        try {
            String result = toolRegistry.execute(toolName, args);
            return new AgentModels.ToolExecution(
                    call.id(), toolName, args, result,
                    AgentModels.ToolStatus.SUCCESS,
                    System.currentTimeMillis() - toolStart
            );
        } catch (IllegalArgumentException e) {
            // 参数校验失败或 JSON 解析异常，明确告诉模型哪里不对
            String errorObs = "[TOOL_ERROR] 参数无效: " + e.getMessage() + "。请检查参数格式后重试。";
            log.warn("Tool [{}] arg error: {}", toolName, e.getMessage());
            return new AgentModels.ToolExecution(
                    call.id(), toolName, args, errorObs,
                    AgentModels.ToolStatus.ERROR,
                    System.currentTimeMillis() - toolStart
            );
        } catch (Exception e) {
            // 业务/系统异常：不要把整段 Java 堆栈喂给模型（浪费 Token 且干扰推理）
            String errorObs = "[TOOL_ERROR] 工具执行失败: " + e.getMessage() + "。请尝试更换参数或采用其他方式回答。";
            log.error("Tool [{}] execution failed", toolName, e);
            return new AgentModels.ToolExecution(
                    call.id(), toolName, args, errorObs,
                    AgentModels.ToolStatus.ERROR,
                    System.currentTimeMillis() - toolStart
            );
        }
    }
}
