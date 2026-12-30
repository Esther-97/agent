package com.example.demo01;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class RagDataInitializer implements ApplicationRunner {

    private final HybridRagService hybridRagService;

    public RagDataInitializer(HybridRagService hybridRagService) {
        this.hybridRagService = hybridRagService;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        hybridRagService.ingestRawText(
                "系统报 ERR_GW_5042 时，代表下游行情网关连接池耗尽，需将 max-connections 调大至 200 并重启节点。",
                "运维手册.md"
        );
        hybridRagService.ingestRawText(
                "公司差旅报销规定：一线城市住宿标准为每天不超过 600 元，二线城市每天不超过 450 元，需在行程结束后 7 个工作日内提交发票。",
                "行政制度.md"
        );
        hybridRagService.ingestRawText(
                "订单超时未支付将在 30 分钟后自动关闭，库存会通过延迟队列异步回滚。",
                "交易系统设计.md"
        );
        System.out.println(">>> [RAG] 初始知识库语料加载完成");
    }
}