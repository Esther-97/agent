package com.example.demo01;

public record RetrievedChunk(
        String chunkId,
        String text,
        String source,
        double score
) {
}
