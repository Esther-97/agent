package com.example.demo01;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import org.springframework.stereotype.Component;

@Component
public class OrderTools {
    @Tool("根据订单号查询订单状态和金额")
    public String queryOrder(@P("订单号，例如 ORD-1001") String orderId) {
        if ("ORD-1001".equals(orderId)) {
            return "{\"orderId\":\"ORD-1001\",\"status\":\"PAID\",\"amount\":199.0}";
        }
        return "未找到订单: " + orderId;
    }
}
