package com.nexus.agent.eval;

import java.util.List;
import java.util.Map;

/**
 * 评测基准用例 —— 输入(场景+需求) + 可独立评分的检查项(Check)。
 * Check 类型:
 *  - run-succeeded        运行必须成功
 *  - artifact-exists      沙箱交付物存在(文件或目录)
 *  - artifact-contains    交付物包含关键内容(规格落地证据)
 *  - scan-clean           静态扫描零高危发现(质量门禁)
 *  - sql-check            数据集查询结果符合预期(规则有效性)
 * 生产环境可扩展 LLM-as-Judge(接入真实模型后), 演示模式用确定性规则 Judge, 保证可复现。
 */
public record EvalCase(
        String id,
        String name,
        String description,
        String scenarioId,
        String requirement,
        List<Check> checks) {

    public record Check(String name, String type, Map<String, String> params) {

        public static Check runSucceeded() {
            return new Check("运行成功", "run-succeeded", Map.of());
        }

        public static Check artifactExists(String name, String path) {
            return new Check(name, "artifact-exists", Map.of("path", path));
        }

        public static Check artifactContains(String name, String path, String contains) {
            return new Check(name, "artifact-contains", Map.of("path", path, "contains", contains));
        }

        public static Check scanClean(String name, String path) {
            return new Check(name, "scan-clean", Map.of("path", path));
        }

        public static Check sqlCheck(String name, String query, String expect) {
            return new Check(name, "sql-check", Map.of("query", query, "expect", expect));
        }
    }
}
