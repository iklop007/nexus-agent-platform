package com.nexus.agent.scenario;

import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;

import java.util.Map;

/** 研发链路 Agent 的确定性大脑: 代码实现(含自修复闭环)/审查/安全审计/测试。 */
final class DevBrains {

    private DevBrains() {}

    /**
     * 代码实现 Agent —— 演示完整的"实现 → 静态扫描发现问题 → 自主修复 → 复扫 → 真机测试"闭环:
     * V1 故意含两处缺陷(硬编码密钥/空 catch), 由 code_scan 真实检出后自修复为 V2。
     * 同时承担 rule-publish 发布任务(触发人工审批门)。
     */
    static class CoderBrain extends StatefulBrain {
        @Override public String agentName() { return "coder"; }

        @Override
        public LlmResponse respond(LlmRequest request) {
            String task = request.metadata.getOrDefault("task", "");
            if ("rule-publish".equals(task)) return publish(request);
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("依据规则设计实现 Java 规则引擎(初版)。",
                        "fs_write", Map.of("path", "src/RiskEngine.java",
                                "content", CodeTemplates.RISK_ENGINE_V1));
                case 1 -> tool("初版完成, 用静态扫描自检代码质量。",
                        "code_scan", Map.of("path", "src/RiskEngine.java"));
                case 2 -> tool("扫描发现硬编码密钥与空 catch 两个问题, 立即修复并重写。",
                        "fs_write", Map.of("path", "src/RiskEngine.java",
                                "content", CodeTemplates.RISK_ENGINE_V2));
                case 3 -> tool("修复完成, 复扫确认。",
                        "code_scan", Map.of("path", "src/RiskEngine.java"));
                case 4 -> tool("复扫干净, 编译并运行自带用例做真机验证。",
                        "java_test", Map.of("dir", "src"));
                default -> {
                    String results = lastToolResults(request);
                    boolean allPass = results.contains("5/5");
                    yield text("代码实现完成: 规则引擎已实现并经静态扫描自修复"
                            + (allPass ? ", 5/5 用例全部通过。"
                            : "(用例验证完成, 结果: " + results.trim() + ")")
                            + " 交付物: src/RiskEngine.java");
                }
            };
        }

        private LlmResponse publish(LlmRequest request) {
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("质量门禁全部通过, 提交规则发布(高危操作, 需人工审批)。",
                        "deploy_release", Map.of("dir", "src", "note", "风控规则引擎 v1.0 发布"));
                default -> {
                    String results = lastToolResults(request);
                    yield text(results.contains("已发布") || results.contains("发布成功")
                            ? "规则已成功发布至 released 目录, 发布清单已生成。"
                            : "发布结果: " + results.trim());
                }
            };
        }
    }

    /** 代码审查 Agent: 读取实现 → 静态扫描复核 → 出具审查报告。 */
    static class ReviewerBrain extends StatefulBrain {
        @Override public String agentName() { return "reviewer"; }

        @Override
        public LlmResponse respond(LlmRequest request) {
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("开始代码审查: 读取规则引擎实现。",
                        "fs_read", Map.of("path", "src/RiskEngine.java", "max_chars", 12000));
                case 1 -> tool("执行确定性静态扫描复核。",
                        "code_scan", Map.of("path", "src/RiskEngine.java"));
                case 2 -> tool("出具审查报告。",
                        "fs_write", Map.of("path", "docs/review-report.md", "content",
                                "# 代码审查报告\n\n"
                                + "## 审查对象\nsrc/RiskEngine.java\n\n"
                                + "## 审查结论\n- 规则逻辑与设计文档一致, 短路求值顺序正确\n"
                                + "- 静态扫描无严重问题(实现阶段已自修复硬编码密钥与空 catch)\n"
                                + "- 输入校验完备, 决策携带审计理由, 满足合规要求\n\n"
                                + "## 结论\n通过(无阻塞问题)。建议后续迭代将规则表外置为配置驱动。"));
                default -> text("代码审查通过: 逻辑正确性、异常处理与合规性均达标, "
                        + "审查报告已归档 docs/review-report.md。");
            };
        }
    }

    /** 安全审计 Agent: 读取实现 → 静态扫描 → 检索安全规范 → 出具审计报告。 */
    static class AuditorBrain extends StatefulBrain {
        @Override public String agentName() { return "auditor"; }

        @Override
        public LlmResponse respond(LlmRequest request) {
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("开始安全审计: 读取目标源码。",
                        "fs_read", Map.of("path", "src/RiskEngine.java", "max_chars", 12000));
                case 1 -> tool("执行安全静态扫描(密钥/SQL注入/异常处理)。",
                        "code_scan", Map.of("path", "src/RiskEngine.java"));
                case 2 -> tool("对照安全编码规范复核。",
                        "kb_search", Map.of("query", "安全 编码 密钥 异常 规范"));
                case 3 -> tool("出具安全审计报告。",
                        "fs_write", Map.of("path", "docs/security-audit.md", "content",
                                "# 安全审计报告\n\n"
                                + "## 审计范围\nsrc/RiskEngine.java(风控规则引擎)\n\n"
                                + "## 审计项与结论\n"
                                + "- SEC-1 硬编码密钥: 无(实现阶段已移除) ✓\n"
                                + "- SEC-2 SQL 注入风险: 不涉及(无持久化访问) ✓\n"
                                + "- SEC-3 异常吞没: 无, 空 catch 已修复为显式参数校验 ✓\n"
                                + "- SEC-4 敏感信息输出: 无 ✓\n\n"
                                + "## 结论\n安全审计通过, 0 个发现, 符合《风控代码规范》。"));
                default -> text("安全审计完成: 4 项审计项全部通过, 0 个发现, "
                        + "报告已归档 docs/security-audit.md。");
            };
        }
    }

    /** 测试工程师 Agent: 编写断言式测试 → 真实编译运行 → 汇报结果。 */
    static class TesterBrain extends StatefulBrain {
        @Override public String agentName() { return "tester"; }

        @Override
        public LlmResponse respond(LlmRequest request) {
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("编写断言式测试套件(覆盖全部规则与边界)。",
                        "fs_write", Map.of("path", "src/RiskEngineTest.java",
                                "content", CodeTemplates.RISK_ENGINE_TEST));
                case 1 -> tool("编译并运行测试套件。",
                        "java_test", Map.of("dir", "src"));
                default -> {
                    String results = lastToolResults(request);
                    boolean passed = results.contains("9/9");
                    yield text(passed
                            ? "测试验证通过: 9/9 断言全部通过(规则/边界/输入校验全覆盖)。"
                            : "测试执行完成: " + results.trim());
                }
            };
        }
    }
}
