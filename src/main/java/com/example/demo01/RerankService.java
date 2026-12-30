package com.example.demo01;

import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

@Service
public class RerankService {
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    // 默认以硅基流动为例，也兼容 Jina 等标准 Rerank 接口
    @Value("${rag.rerank.url:https://api.siliconflow.cn/v1}")
    private String rerankUrl;

    @Value("${rag.rerank.api-key:sk-teamo-c63722144e798b3f9f1ddc8b9f90653d1f14d1901329c4e3}")
    private String apiKey;

    @Value("${rag.rerank.model:BAAI/bge-reranker-v2-m3}")
    private String model;

    public RerankService() {}

    public RerankService(String rerankUrl, String apiKey, String model) {
        this.rerankUrl = rerankUrl;
        this.apiKey = apiKey;
        this.model = model;
    }

    public List<RetrievedChunk> rerank(String query, List<RetrievedChunk> candidates, int topN) {
        System.out.println(">>> [DEBUG] 进入 RerankService.rerank(), apiKey=" + (apiKey == null ? "null" : "length=" + apiKey.length()));
        if (candidates.isEmpty() || apiKey == null || apiKey.isBlank()) {
            System.err.println("⚠️ Rerank 未触发（降级为纯 RRF）：apiKey=" + (apiKey == null ? "null" : "blank"));
            return candidates.stream().limit(topN).toList();
        }

        try {
            Map<String, Object> body = Map.of(
                    "model", model,
                    "query", query,
                    "documents", candidates.stream().map(RetrievedChunk::text).toList(),
                    "top_n", Math.min(topN, candidates.size())
            );

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(rerankUrl))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(15))
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new RuntimeException("Rerank HTTP " + response.statusCode() + ": " + response.body());
            }

            JsonNode results = objectMapper.readTree(response.body()).path("results");
            List<RetrievedChunk> reranked = new ArrayList<>();
            for (JsonNode item : results) {
                int idx = item.path("index").asInt();
                double relevanceScore = item.path("relevance_score").asDouble();
                RetrievedChunk origin = candidates.get(idx);
                reranked.add(new RetrievedChunk(origin.chunkId(), origin.text(), origin.source(), relevanceScore));
            }
            return reranked;
        } catch (Exception e) {
            throw new RuntimeException("Rerank 精排失败", e);
        }
    }
}
