package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;

import java.util.List;
import java.util.Map;

/** 风控数据查询 —— 只读, 在确定性 SQL 引擎上执行受控查询(生产环境对接数仓)。 */
public class SqlQueryTool {

    public final ToolSpec spec;

    public SqlQueryTool() {
        spec = new ToolSpec(
                "sql_query",
                "对风控数据集(交易/用户/设备风险)执行只读 SELECT 查询, 支持 WHERE/ORDER BY/LIMIT 与聚合(COUNT/SUM/AVG/MAX/MIN)。用于验证风控规则的命中率与阈值有效性。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "query", Map.of("type", "string", "description", "SELECT 查询语句, 如 SELECT COUNT(*) FROM transactions WHERE amount > 5000"),
                                "schema", Map.of("type", "boolean", "description", "true 时返回可用数据表结构")),
                        "required", List.of("query")),
                RiskLevel.READ_ONLY,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    if (Boolean.TRUE.equals(input.get("schema"))) {
                        return ToolResult.ok(ctx.sql().schema(), System.currentTimeMillis() - t0);
                    }
                    try {
                        SqlEngine.Result result = ctx.sql().query(FsReadTool.str(input, "query"));
                        return ToolResult.ok(SqlEngine.render(result, 50), System.currentTimeMillis() - t0);
                    } catch (IllegalArgumentException e) {
                        return ToolResult.error(e.getMessage(), System.currentTimeMillis() - t0);
                    }
                });
    }
}
