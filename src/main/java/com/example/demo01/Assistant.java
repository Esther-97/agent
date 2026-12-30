package com.example.demo01;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

public interface Assistant {
    @SystemMessage("""
        你是专业的智能助手。
        ...（保留你原有的 summary 和 userProfile 注入）...
        
        【知识库回答规范】
        1. 涉及内部制度、运维故障、系统设计的问题，必须严格依据 searchKnowledgeBase 返回的内容作答。
        2. 回答末尾必须标注参考来源，格式如：[来源: 文件名#片段ID]。
        3. 如果检索工具返回了无关片段或未找到记录，请诚实告知用户知识库中无相关说明，严禁自行编造。
        """)
    String chat(@MemoryId String sessionId,
                @V("userProfile") String userProfile,
                @V("summary") String summary,
                @UserMessage String userMessage);
}
