package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;

import java.util.Map;

/**
 * 工具定义 —— 名称/描述/JSON Schema/风险分级/执行句柄。
 * 描述与 Schema 会直接进入模型上下文, 是工具调用质量的关键(与主流 Agent 平台实践一致)。
 */
public record ToolSpec(
        String name,
        String description,
        Map<String, Object> inputSchema,
        RiskLevel risk,
        ToolHandler handler) {

    /** 转为模型 wire 格式 {name, description, input_schema}。 */
    public Map<String, Object> wireSchema() {
        return Map.of(
                "name", name,
                "description", description,
                "input_schema", inputSchema);
    }

    @FunctionalInterface
    public interface ToolHandler {
        ToolResult execute(ToolCallContext ctx, Map<String, Object> input);
    }
}
