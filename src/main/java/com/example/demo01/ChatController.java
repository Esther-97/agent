package com.example.demo01;

import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;

@RestController
public class ChatController {

    private final LlmClient llmClient;

    private final ToolChatService toolChatService;

    private final ReActAgentService reActAgentService;

    private final Assistant assistant;

    private final AsyncSummaryService summaryService;

    private final LongTermMemoryService longTermMemoryService;

    public ChatController(LlmClient llmClient, ToolChatService toolChatService, ReActAgentService reActAgentService,Assistant assistant,AsyncSummaryService summaryService,LongTermMemoryService longTermMemoryService) {
        this.llmClient = llmClient;
        this.toolChatService = toolChatService;
        this.reActAgentService = reActAgentService;
        this.assistant = assistant;
        this.summaryService = summaryService;
        this.longTermMemoryService = longTermMemoryService;
    }

//    @GetMapping("/chat")
//    public Mono<ChatModels.ChatResponse> chat(@RequestParam String prompt) {
//        return llmClient.chat(prompt);
//    }
//
//    @GetMapping("/chat/structured")
//    public Mono<ChatModels.IntentResult> structured(@RequestParam String prompt) {
//        return llmClient.extractIntent(prompt);
//    }
//
//    @GetMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
//    public Flux<ServerSentEvent<String>> stream(@RequestParam String prompt) {
//        return llmClient.streamChat(prompt)
//                .map(chunk -> ServerSentEvent.<String>builder()
//                        .event("message")
//                        .data(chunk)
//                        .build())
//                .concatWithValues(ServerSentEvent.<String>builder()
//                        .event("done")
//                        .data("[DONE]")
//                        .build());
//    }

    @GetMapping("/chat/tools")
    public Mono<String> chatWithTools(@RequestParam String q) {
        return Mono.fromCallable(() -> toolChatService.chat(q))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/chat/react")
    public Mono<AgentModels.AgentResult> reactChat(
            @RequestParam String q,
            @RequestParam(defaultValue = "6") int maxSteps) {
        return Mono.fromCallable(() -> reActAgentService.run(q, maxSteps))
                .subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/chat/lc4j")
    public Mono<String> chatLc4j(
            @RequestParam String userId,
            @RequestParam String sessionId,
            @RequestParam String q) {
        return Mono.fromCallable(() -> {
            String userProfile = longTermMemoryService.getUserProfile(userId);
            String summary = summaryService.getSummary(sessionId);

            String reply = assistant.chat(sessionId, userProfile, summary, q);

            // 两条异步写路径并行触发，不阻塞主响应
            summaryService.triggerIfNeeded(sessionId);
            longTermMemoryService.extractAsync(userId, q, reply);

            return reply;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @GetMapping("/chat/lc4j/summary")
    public String getSummary(@RequestParam String sessionId) {
        return summaryService.getSummary(sessionId);
    }

    @GetMapping("/chat/lc4j/profile")
    public Map<String, String> getProfile(@RequestParam String userId) {
        return longTermMemoryService.getRawFacts(userId);
    }
}