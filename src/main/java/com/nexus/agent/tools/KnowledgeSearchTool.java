package com.nexus.agent.tools;

import com.nexus.agent.security.PolicyEngine.RiskLevel;

import java.util.List;
import java.util.Map;

/** 知识库检索 —— 只读, TF-IDF 全文检索, 返回 top-k 文档与命中片段。 */
public class KnowledgeSearchTool {

    public final ToolSpec spec;

    public KnowledgeSearchTool() {
        spec = new ToolSpec(
                "kb_search",
                "在企业知识库中检索与查询相关的文档(风控规则手册/监管合规/代码规范等), 返回相关度排序的文档摘要与命中片段。进行规则设计前应先用它获取约束与最佳实践。",
                Map.of("type", "object",
                        "properties", Map.of(
                                "query", Map.of("type", "string", "description", "检索查询, 用关键词描述要查找的规范/约束"),
                                "top_k", Map.of("type", "integer", "description", "返回文档数, 默认 3")),
                        "required", List.of("query")),
                RiskLevel.READ_ONLY,
                (ctx, input) -> {
                    long t0 = System.currentTimeMillis();
                    int k = input.get("top_k") instanceof Number n ? n.intValue() : 3;
                    List<Map<String, Object>> hits = ctx.knowledge()
                            .search(FsReadTool.str(input, "query"), Math.max(1, Math.min(k, 8)));
                    if (hits.isEmpty()) {
                        return ToolResult.ok("未检索到相关文档。可调整关键词重试。", System.currentTimeMillis() - t0);
                    }
                    StringBuilder sb = new StringBuilder("知识库检索命中 ").append(hits.size()).append(" 篇:\n");
                    for (Map<String, Object> h : hits) {
                        sb.append("\n【").append(h.get("title")).append("】")
                          .append(" [").append(h.get("category")).append("]")
                          .append(" 相关度 ").append(h.get("score")).append("\n")
                          .append(h.get("snippet")).append("\n");
                    }
                    return ToolResult.ok(sb.toString(), System.currentTimeMillis() - t0);
                });
    }
}
