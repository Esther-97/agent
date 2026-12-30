package com.example.demo01;

import io.netty.channel.ChannelOption;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

@Component
public class LlmClient {

    private final WebClient webClient;
    private final LlmProperties properties;
    private final ObjectMapper objectMapper;

    public LlmClient(WebClient.Builder builder, LlmProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;

        HttpClient httpClient = HttpClient.create()
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 10_000)
                .responseTimeout(Duration.ofSeconds(60));

        this.webClient = builder
                .baseUrl(properties.baseUrl())
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.apiKey())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

//    public Mono<ChatModels.ChatResponse> chat(String prompt) {
//        var request = new ChatModels.ChatRequest(
//                properties.model(),
//                List.of(new ChatModels.ChatMessage("user", prompt)),
//                false
//        );
//
//        return webClient.post()
//                .uri("/chat/completions")
//                .bodyValue(request)
//                .retrieve()
//                .bodyToMono(ChatModels.ChatResponse.class);
//    }
//
//    public Mono<ChatModels.IntentResult> extractIntent(String userInput) {
//        String systemPrompt = """
//            你是一个意图识别助手。请严格只输出合法的 JSON 对象，不要包含任何额外说明或 Markdown 标记。
//            JSON 结构必须包含以下字段：
//            - "intent": 字符串，用户意图分类（如：查询订单、退款申请、技术咨询、其他）
//            - "confidence": 浮点数，置信度（0.0 到 1.0）
//            - "entities": 字符串数组，提取出的关键实体（如订单号、商品名、时间等）
//            """;
//
//        var request = new ChatModels.ChatRequest(
//                properties.model(),
//                List.of(
//                        new ChatModels.ChatMessage("system", systemPrompt),
//                        new ChatModels.ChatMessage("user", userInput)
//                ),
//                false,
//                ChatModels.ResponseFormat.jsonObject()
//        );
//
//        return webClient.post()
//                .uri("/chat/completions")
//                .bodyValue(request)
//                .retrieve()
//                .bodyToMono(ChatModels.ChatResponse.class)
//                .map(resp -> {
//                    String rawContent = resp.choices().get(0).message().content();
//                    return parseJson(rawContent, ChatModels.IntentResult.class);
//                });
//    }
//
//    // 兜底清洗：防止模型偶尔在 JSON 外层套 ```json ... ```
//    private <T> T parseJson(String raw, Class<T> clazz) {
//        String cleaned = raw.trim();
//        if (cleaned.startsWith("```")) {
//            cleaned = cleaned.replaceAll("^```(?:json)?\\s*", "")
//                    .replaceAll("\\s*```$", "");
//        }
//        try {
//            return objectMapper.readValue(cleaned, clazz);
//        } catch (Exception e) {
//            throw new IllegalStateException("模型输出反序列化失败，原始内容: " + raw, e);
//        }
//    }
//
//    public Flux<String> streamChat(String prompt) {
//        var request = new ChatModels.ChatRequest(
//                properties.model(),
//                List.of(new ChatModels.ChatMessage("user", prompt)),
//                null,
//                null,
//                true // 关键：开启流式输出
//        );
//
//        return webClient.post()
//                .uri("/chat/completions")
//                .accept(MediaType.TEXT_EVENT_STREAM)
//                .bodyValue(request)
//                .retrieve()
//                .bodyToFlux(String.class) // WebFlux 会自动剥离 "data: " 前缀，按条吐出内容
//                .takeUntil("[DONE]"::equals)
//                .filter(data -> !"[DONE]".equals(data) && !data.isBlank())
//                .mapNotNull(this::extractDeltaContent)
//                .filter(content -> !content.isEmpty());
//    }

    public ChatModels.ChatResponse chatWithTools(
            List<ChatModels.Message> messages,
            List<ChatModels.ToolDefinition> tools
    ) {
        var request = ChatModels.ChatRequest.withTools(properties.model(), messages, tools);

        return webClient.post()
                .uri("/chat/completions")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(ChatModels.ChatResponse.class)
                .block();
    }

    private String extractDeltaContent(String data) {
        try {
            JsonNode root = objectMapper.readTree(data);
            JsonNode contentNode = root.path("choices").path(0).path("delta").path("content");
            return (contentNode.isMissingNode() || contentNode.isNull()) ? null : contentNode.asText();
        } catch (Exception e) {
            // 忽略偶发的心跳或非标准行，避免整条流中断
            return null;
        }
    }
}
