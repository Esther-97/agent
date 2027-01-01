package com.example.demo01;

import dev.langchain4j.mcp.McpToolProvider;
import dev.langchain4j.mcp.client.DefaultMcpClient;
import dev.langchain4j.mcp.client.McpClient;
import dev.langchain4j.mcp.client.transport.McpTransport;
import dev.langchain4j.mcp.client.transport.stdio.StdioMcpTransport;
import dev.langchain4j.service.tool.ToolProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;
import java.util.Map;

@Configuration
public class McpConfig {
    @Bean(destroyMethod = "close")
    public McpClient workspaceMcpClient(
            @Value("${mcp.workspace.node-cmd}") String nodeCmd,
            @Value("${mcp.workspace.server-script}") String serverScript,
            @Value("${mcp.workspace.root-dir}") String rootDir
    ) {
        McpTransport transport = new StdioMcpTransport.Builder()
                .command(List.of(nodeCmd, serverScript))
                .environment(Map.of("MCP_WORKSPACE_DIR", rootDir))
                .logEvents(true) // 输出 JSON-RPC 收发日志
                .build();

        return new DefaultMcpClient.Builder()
                .key("workspace-mcp")
                .clientName("java-agent-host")
                .toolExecutionTimeout(Duration.ofSeconds(15))
                .transport(transport)
                .build();
    }

    @Bean
    public ToolProvider mcpToolProvider(McpClient workspaceMcpClient) {
        return McpToolProvider.builder()
                .mcpClients(List.of(workspaceMcpClient))
                .build();
    }
}
