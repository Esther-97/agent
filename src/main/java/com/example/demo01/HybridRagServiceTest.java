package com.example.demo01;

import org.junit.Test;

import java.util.List;

public class HybridRagServiceTest {
    @Test
    public void testHybridSearchWithRerank() throws Exception {
        System.out.println(">>> [DEBUG] 当前运行版本: v2");
        // 填入你的硅基流动（或其他平台）Key；如果传 "" 则自动降级为纯 RRF 结果
        RerankService rerankService = new RerankService(
                "https://api.siliconflow.cn/v1/rerank",
                System.getenv("sk-teamo-c63722144e798b3f9f1ddc8b9f90653d1f14d1901329c4e3"),
                "BAAI/bge-reranker-v2-m3"
        );
        HybridRagService rag = new HybridRagService(rerankService);

        rag.ingestRawText("系统报 ERR_GW_5042 时，代表下游行情网关连接池耗尽，需将 max-connections 调大至 200 并重启节点。", "运维手册.md");
        rag.ingestRawText("公司差旅报销规定：一线城市住宿标准为每天不超过 600 元，需在行程结束后 7 个工作日内提交发票。", "行政制度.md");
        rag.ingestRawText("订单超时未支付将在 30 分钟后自动关闭，库存会通过延迟队列异步回滚。", "交易系统设计.md");

        System.out.println("=== 测试 2：语义模糊 + Rerank 精排 ===");
        List<RetrievedChunk> results = rag.hybridSearch("出差住酒店最多能报多少钱", 3);
        for (RetrievedChunk c : results) {
            System.out.printf("[Rerank=%.4f] [%s] %s%n", c.score(), c.chunkId(), c.text());
        }
    }

    private void printResults(List<RetrievedChunk> list) {
        for (RetrievedChunk c : list) {
            System.out.printf("[RRF=%.4f] [%s] %s%n", c.score(), c.chunkId(), c.text());
        }
    }
}
