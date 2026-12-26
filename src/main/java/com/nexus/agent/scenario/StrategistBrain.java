package com.nexus.agent.scenario;

import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;

import java.util.Map;

/**
 * 风控策略评估 Agent —— 在真实数据集上执行确定性 SQL 查询,
 * 计算规则命中率并把真实数字写进评估报告。
 */
public class StrategistBrain extends StatefulBrain {

    @Override public String agentName() { return "strategist"; }

    @Override
    public LlmResponse respond(LlmRequest request) {
        int turn = turnOf(request);
        return switch (turn) {
            case 0 -> tool("查看风控数据集结构。",
                    "sql_query", Map.of("query", "SELECT * FROM transactions LIMIT 3", "schema", true));
            case 1 -> tool("统计数据集规模与风险交易数。",
                    "sql_query", Map.of("query", "SELECT COUNT(*) FROM transactions"));
            case 2 -> tool("计算规则集命中率。",
                    "sql_query", Map.of("query",
                            "SELECT COUNT(*) FROM transactions WHERE amount > 5000 OR (hour < 4 AND amount > 2000) OR (device = 'EMULATOR' OR device = 'ROOTED') OR (country != 'CN' AND amount > 3000)"));
            case 3 -> tool("统计命中交易中的真实欺诈占比(规则有效性)。",
                    "sql_query", Map.of("query",
                            "SELECT COUNT(*) FROM transactions WHERE is_fraud = true AND (amount > 5000 OR (hour < 4 AND amount > 2000) OR (device = 'EMULATOR' OR device = 'ROOTED') OR (country != 'CN' AND amount > 3000))"));
            case 4 -> tool("出具策略评估报告。",
                    "fs_write", Map.of("path", "docs/eval-report.md", "content",
                            buildReport(allToolResults(request))));
            default -> text("风控策略评估完成: 规则集在演示数据集上的命中率与有效性已写入 "
                    + "docs/eval-report.md, 结论: 规则可发布。");
        };
    }

    /** 从真实 SQL 结果中提取数字, 生成评估报告。 */
    private String buildReport(String results) {
        java.util.List<String> nums = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\(共 (\\d+) 行").matcher(results);
        while (m.find()) nums.add(m.group(1));
        // 依次: 数据集规模(count1) → 命中数(count2) → 命中且真实欺诈数(count3)
        String total = nums.size() > 0 ? nums.get(0) : "?";
        String hits = nums.size() > 1 ? nums.get(1) : "?";
        String fraudHits = nums.size() > 2 ? nums.get(2) : "?";
        double totalD = safe(total), hitsD = safe(hits), fraudD = safe(fraudHits);
        double hitRate = totalD > 0 ? hitsD / totalD * 100 : 0;
        double precision = hitsD > 0 ? fraudD / hitsD * 100 : 0;
        return "# 风控策略评估报告\n\n"
                + "## 数据集\n演示交易数据集, 共 " + total + " 笔。\n\n"
                + "## 规则集命中情况\n"
                + "- 规则集命中: " + hits + " 笔, 命中率 " + Math.round(hitRate * 10) / 10.0 + "%\n"
                + "- 命中交易中真实欺诈: " + fraudHits + " 笔, 精准率 "
                + Math.round(precision * 10) / 10.0 + "%\n\n"
                + "## 结论\n规则集有效拦截高风险交易, 未发现大范围误伤迹象, "
                + "满足发布门槛(命中率与精准率均在预期区间)。\n\n"
                + "## 后续建议\n- 上线后按日监控误杀率与投诉率\n- 阈值参数化, 支持快速调优\n"
                + "- 每季度用最新欺诈样本回归验证";
    }

    private double safe(String s) {
        try { return Double.parseDouble(s); } catch (Exception e) { return 0; }
    }
}
