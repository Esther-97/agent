package com.example.demo01;

import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.document.*;
import org.apache.lucene.index.*;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.*;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
public class InMemoryBm25Store {
    private final Directory directory = new ByteBuffersDirectory();
    private final Analyzer analyzer = new SmartChineseAnalyzer();

    public void addAll(List<RetrievedChunk> chunks) throws IOException {
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        try (IndexWriter writer = new IndexWriter(directory, config)) {
            for (RetrievedChunk chunk : chunks) {
                Document doc = new Document();
                doc.add(new StringField("chunkId", chunk.chunkId(), Field.Store.YES));
                doc.add(new StringField("source", chunk.source(), Field.Store.YES));
                doc.add(new TextField("text", chunk.text(), Field.Store.YES));
                writer.addDocument(doc);
            }
            writer.commit();
        }
    }

    public List<RetrievedChunk> search(String queryText, int topK) {
        List<RetrievedChunk> results = new ArrayList<>();
        try (IndexReader reader = DirectoryReader.open(directory)) {
            IndexSearcher searcher = new IndexSearcher(reader);
            QueryParser parser = new QueryParser("text", analyzer);
            // 转义特殊字符（如错误码中的冒号、斜杠），防止 QueryParser 报错
            Query query = parser.parse(QueryParser.escape(queryText));

            TopDocs topDocs = searcher.search(query, topK);
            for (ScoreDoc sd : topDocs.scoreDocs) {
                Document doc = searcher.storedFields().document(sd.doc);
                results.add(new RetrievedChunk(
                        doc.get("chunkId"),
                        doc.get("text"),
                        doc.get("source"),
                        sd.score
                ));
            }
        } catch (Exception e) {
            throw new RuntimeException("BM25 检索失败", e);
        }
        return results;
    }
}

