package com.example.demo01;

import org.springframework.stereotype.Service;

import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.document.loader.FileSystemDocumentLoader;
import dev.langchain4j.data.document.parser.apache.tika.ApacheTikaDocumentParser;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.embedding.onnx.bgesmallzhv15.BgeSmallZhV15EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.inmemory.InMemoryEmbeddingStore;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

@Service
public class HybridRagService {
    private static final int RRF_K = 60;
    private static final int RECALL_TOP_K = 20;   // 单路粗排召回数
    private static final int RRF_TOP_K = 15;      // RRF 融合后送给 Rerank 的候选数

    private final EmbeddingModel embeddingModel = new BgeSmallZhV15EmbeddingModel();
    private final InMemoryEmbeddingStore<TextSegment> vectorStore = new InMemoryEmbeddingStore<>();
    private final InMemoryBm25Store bm25Store = new InMemoryBm25Store();
    private final RerankService rerankService;

    // 构造器注入（Spring 会自动注入；JUnit 单元测试也可以手动 new 传进来）
    public HybridRagService(RerankService rerankService) {
        this.rerankService = rerankService;
    }

    /**
     * 混合检索：向量(Top 20, minScore=0.45) + BM25(Top 20) -> RRF(Top 15) -> Rerank(finalTopK)
     */
    public List<RetrievedChunk> hybridSearch(String query, int finalTopK) {
        // 1. 向量召回（加 minScore 过滤掉明显无关的噪声）
        Embedding queryEmbedding = embeddingModel.embed(query).content();
        List<EmbeddingMatch<TextSegment>> vectorMatches = vectorStore.search(
                EmbeddingSearchRequest.builder()
                        .queryEmbedding(queryEmbedding)
                        .maxResults(RECALL_TOP_K)
                        .minScore(0.45)
                        .build()
        ).matches();

        List<RetrievedChunk> vectorResults = vectorMatches.stream()
                .map(m -> new RetrievedChunk(
                        m.embedded().metadata().getString("chunkId"),
                        m.embedded().text(),
                        m.embedded().metadata().getString("source"),
                        m.score()
                )).toList();

        // 2. BM25 召回
        List<RetrievedChunk> bm25Results = bm25Store.search(query, RECALL_TOP_K);

        // 3. RRF 融合出 Top 15 候选集
        List<RetrievedChunk> candidates = rrfFuse(vectorResults, bm25Results, RRF_TOP_K);

        // 4. Rerank 精排输出最终 Top K（比如 Top 3）
        return rerankService.rerank(query, candidates, finalTopK);
//        return candidates.stream().limit(finalTopK).toList();
    }

    private List<RetrievedChunk> rrfFuse(List<RetrievedChunk> vectorList,
                                         List<RetrievedChunk> bm25List,
                                         int topK) {
        Map<String, Double> scoreMap = new HashMap<>();
        Map<String, RetrievedChunk> chunkMap = new HashMap<>();

        for (int i = 0; i < vectorList.size(); i++) {
            RetrievedChunk c = vectorList.get(i);
            chunkMap.putIfAbsent(c.chunkId(), c);
            scoreMap.merge(c.chunkId(), 1.0 / (RRF_K + i + 1), Double::sum);
        }

        for (int i = 0; i < bm25List.size(); i++) {
            RetrievedChunk c = bm25List.get(i);
            chunkMap.putIfAbsent(c.chunkId(), c);
            scoreMap.merge(c.chunkId(), 1.0 / (RRF_K + i + 1), Double::sum);
        }

        return scoreMap.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .limit(topK)
                .map(e -> {
                    RetrievedChunk origin = chunkMap.get(e.getKey());
                    return new RetrievedChunk(origin.chunkId(), origin.text(), origin.source(), e.getValue());
                })
                .toList();
    }

    public int ingestRawText(String text, String sourceName) throws IOException {
        Document doc = Document.from(text, Metadata.from("source", sourceName));
        return ingestDocument(doc, sourceName);
    }

    private int ingestDocument(Document doc, String sourceName) throws IOException {
        DocumentSplitter splitter = DocumentSplitters.recursive(300, 50);
        List<TextSegment> rawSegments = splitter.split(doc);

        List<TextSegment> enrichedSegments = new ArrayList<>();
        List<RetrievedChunk> bm25Chunks = new ArrayList<>();

        for (int i = 0; i < rawSegments.size(); i++) {
            String chunkId = sourceName + "#" + i;
            String text = rawSegments.get(i).text();

            Metadata meta = Metadata.from("chunkId", chunkId).put("source", sourceName);
            enrichedSegments.add(TextSegment.from(text, meta));
            bm25Chunks.add(new RetrievedChunk(chunkId, text, sourceName, 0.0));
        }

        // 批量算 Embedding 并写入内存向量库
        List<Embedding> embeddings = embeddingModel.embedAll(enrichedSegments).content();
        vectorStore.addAll(embeddings, enrichedSegments);

        // 写入内存 BM25 索引
        bm25Store.addAll(bm25Chunks);
        return enrichedSegments.size();
    }
}
