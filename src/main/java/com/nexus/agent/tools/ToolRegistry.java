package com.nexus.agent.tools;

import com.nexus.agent.security.Sandbox;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 工具注册表 —— 平台工具的唯一权威目录。
 * Agent 通过能力集引用工具名, 运行时按注册表装配 wire schema 并执行。
 */
@Component
public class ToolRegistry {

    private final Map<String, ToolSpec> tools = new ConcurrentHashMap<>();

    public ToolRegistry(Sandbox sandbox) {
        register(new FsReadTool(sandbox).spec);
        register(new FsWriteTool(sandbox).spec);
        register(new ShellTool(sandbox).spec);
        register(new CodeScanTool(sandbox).spec);
        register(new JavaTestTool(sandbox).spec);
        register(new SqlQueryTool().spec);
        register(new KnowledgeSearchTool().spec);
        register(new DeployReleaseTool(sandbox).spec);
    }

    public void register(ToolSpec spec) {
        tools.put(spec.name(), spec);
    }

    public ToolSpec get(String name) {
        return tools.get(name);
    }

    public List<ToolSpec> all() {
        return new ArrayList<>(tools.values());
    }

    /** 按 Agent 能力集装配 wire schemas(顺序稳定, 保障 prompt 缓存友好)。 */
    public List<Map<String, Object>> schemasFor(List<String> toolNames) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (String name : toolNames) {
            ToolSpec spec = tools.get(name);
            if (spec != null) out.add(spec.wireSchema());
        }
        return out;
    }

    /** 工具目录视图(前端工具与权限面板)。 */
    public List<Map<String, Object>> catalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ToolSpec t : tools.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", t.name());
            row.put("description", t.description());
            row.put("risk", t.risk().name());
            row.put("riskLabel", t.risk().label);
            out.add(row);
        }
        out.sort((a, b) -> String.valueOf(a.get("name")).compareTo(String.valueOf(b.get("name"))));
        return out;
    }

    /** 执行工具调用; 未注册工具返回 error 结果(而不是抛异常)。 */
    public ToolResult execute(String name, ToolCallContext ctx, Map<String, Object> input) {
        long start = System.currentTimeMillis();
        ToolSpec spec = tools.get(name);
        if (spec == null) {
            return ToolResult.error("未知工具: " + name + "(可用工具见系统提示)", System.currentTimeMillis() - start);
        }
        try {
            return spec.handler().execute(ctx, input == null ? Map.of() : input);
        } catch (Sandbox.SandboxException e) {
            return ToolResult.error(e.getMessage(), System.currentTimeMillis() - start);
        } catch (Exception e) {
            return ToolResult.error(name + " 执行异常: " + e.getMessage(), System.currentTimeMillis() - start);
        }
    }
}
