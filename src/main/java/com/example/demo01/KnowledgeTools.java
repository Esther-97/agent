package com.example.demo01;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

@Component
public class KnowledgeTools {
    private final HybridRagService hybridRagService;

    public KnowledgeTools(HybridRagService hybridRagService) {
        this.hybridRagService = hybridRagService;
    }

    @Tool("""
          检索内部知识库文档（包含运维手册、行政制度、交易系统设计等）。
          【何时调用】当用户询问公司制度、系统报错码、业务规则或你不确定的内部事实时，必须调用本工具。
          【何时不调用】日常闲聊、通用编程常识、简单数学计算，禁止调用本工具。
          【多跳检索】如果用户问题涉及多个独立主题（例如对比 A 和 B），请拆分后多次调用本工具。
          """)
    public String searchKnowledgeBase(
            @P("经过改写的独立检索词：必须去除'它'、'这个'等上下文指代词，补全主语，提取核心关键词，不要直接照搬用户的口语原话")
            String query) {

        // 打印日志，方便验收时肉眼观察 Agent 的 Query 改写和多跳调用
        System.out.println(">>> [Agentic RAG] 触发知识库检索，改写后的 Query = " + query);

        List<RetrievedChunk> chunks = hybridRagService.hybridSearch(query, 3);

        if (chunks.isEmpty()) {
            return "未检索到相关文档。请尝试提取更核心的关键词或换用同义词再次调用本工具；如果换词后仍无结果，请直接告知用户知识库中无相关记录，严禁编造。";
        }

        return chunks.stream()
                .map(c -> String.format("[来源: %s]\n%s", c.chunkId(), c.text()))
                .collect(Collectors.joining("\n\n---\n\n"));
    }
}
