package com.example.demo01;

import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

@Component
public class ToolRegistry {
    private final ObjectMapper objectMapper;
    private final WebClient httpClient;


    // 核心路由表：工具名 -> Java 执行函数
    private final Map<String, Function<JsonNode, String>> executors = new HashMap<>();
    // 工具清单：发给模型的 JSON Schema
    private final List<ChatModels.ToolDefinition> definitions = new ArrayList<>();

    // 模拟本地数据库（订单表）
    private static final Map<String, String> MOCK_ORDER_DB = Map.of(
            "ORD-1001", "{\"order_id\":\"ORD-1001\",\"status\":\"已发货\",\"amount\":299.00,\"carrier\":\"顺丰速运\"}",
            "ORD-1002", "{\"order_id\":\"ORD-1002\",\"status\":\"待支付\",\"amount\":1580.00,\"carrier\":null}"
    );

    public ToolRegistry(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = WebClient.create();

        registerQueryOrder();
        registerCalculateCompound();
        registerGetWeather();
    }

    public List<ChatModels.ToolDefinition> getDefinitions() {
        return List.copyOf(definitions);
    }

    /**
     * 安全执行工具：任何异常都转为文本返回给模型，不中断 Agent 循环
     */
    public String execute(String toolName, String rawArgumentsJson) {
        Function<JsonNode, String> executor = executors.get(toolName);
        if (executor == null) {
            return "错误：未找到名为 " + toolName + " 的工具";
        }
//        try {
            JsonNode args = objectMapper.readTree(rawArgumentsJson);
            return executor.apply(args);
//        } catch (Exception e) {
//            return "工具执行失败：" + e.getMessage();
//        }
    }

    private void register(String name, String description, Map<String, Object> parameters,
                          Function<JsonNode, String> executor) {
        definitions.add(ChatModels.ToolDefinition.function(name, description, parameters));
        executors.put(name, executor);
    }

    // ==================== 工具 1：查本地 DB ====================

    private void registerQueryOrder() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "order_id", Map.of(
                                "type", "string",
                                "description", "订单编号，例如 ORD-1001"
                        )
                ),
                "required", List.of("order_id")
        );

        register("query_order", "根据订单编号查询本地数据库中的订单状态和金额", schema, args -> {
//            String orderId = args.path("order_id").asText("");
//            if (orderId.isBlank()) {
//                return "参数缺失：必须提供 order_id";
//            }
//            return MOCK_ORDER_DB.getOrDefault(orderId, "未查询到订单：" + orderId);

            String orderId = args.path("order_id").asText("");
            if (!orderId.startsWith("ORD-")) {
                throw new IllegalArgumentException("订单号格式错误，必须以 ORD- 开头，例如 ORD-1001");
            }
            if ("ORD-SLOW".equals(orderId)) {
                try {
                    Thread.sleep(5_000); // 故意超过 3 秒阈值
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("查询被超时中断");
                }
            }
            return MOCK_ORDER_DB.getOrDefault(orderId, "订单号格式错误，必须以 ORD- 开头，例如 ORD-1001，当前订单号是" + orderId);
        });
    }

    // ==================== 工具 2：本地精确计算 ====================

    private void registerCalculateCompound() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "principal", Map.of("type", "number", "description", "本金（元）"),
                        "annual_rate", Map.of("type", "number", "description", "年化利率，小数形式，例如 4% 传 0.04"),
                        "years", Map.of("type", "integer", "description", "投资年限（年）")
                ),
                "required", List.of("principal", "annual_rate", "years")
        );

        register("calculate_compound", "计算按年复利的最终本息总额和总收益", schema, args -> {
            double principal = args.path("principal").asDouble();
            double rate = args.path("annual_rate").asDouble();
            int years = args.path("years").asInt();

            if (principal <= 0 || years <= 0) {
                return "参数错误：本金和年限必须大于 0";
            }

            BigDecimal total = BigDecimal.valueOf(principal * Math.pow(1 + rate, years))
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal profit = total.subtract(BigDecimal.valueOf(principal))
                    .setScale(2, RoundingMode.HALF_UP);

            return String.format("本息总额: %s 元，总收益: %s 元", total, profit);
        });
    }

    // ==================== 工具 3：调用外部 API ====================

    private void registerGetWeather() {
        Map<String, Object> schema = Map.of(
                "type", "object",
                "properties", Map.of(
                        "city", Map.of(
                                "type", "string",
                                "description", "城市英文名或拼音，例如 Shanghai、Beijing"
                        )
                ),
                "required", List.of("city")
        );

        register("get_weather", "查询指定城市的实时天气", schema, args -> {
            String city = args.path("city").asText("");
            if (city.isBlank()) {
                return "参数缺失：必须提供 city";
            }
            try {
                // wttr.in 免费免 Key，format=3 只返回精简的一行天气（避免冗长 JSON 污染上下文）
                String weather = httpClient.get()
                        .uri("https://wttr.in/{city}?format=3", city)
                        .retrieve()
                        .bodyToMono(String.class)
                        .timeout(Duration.ofSeconds(5))
                        .block();
                return weather != null ? weather.trim() : "未获取到天气数据";
            } catch (Exception e) {
                // 如果本地网络不通，可降级为 Mock 数据方便跑通链路
                return city + ": 晴，18°C（外部天气接口超时，已降级返回模拟数据）";
            }
        });
    }
}
