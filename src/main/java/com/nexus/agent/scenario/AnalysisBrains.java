package com.nexus.agent.scenario;

import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;

import java.util.Map;

/** 需求分析师 + 规则设计师 的确定性大脑(知识驱动: 检索 → 沉淀规格/设计)。 */
final class AnalysisBrains {

    private AnalysisBrains() {}

    /** 需求分析师: 检索反欺诈规范与监管要求 → 产出需求规格。 */
    static class AnalystBrain extends StatefulBrain {
        @Override public String agentName() { return "analyst"; }

        @Override
        public LlmResponse respond(LlmRequest request) {
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("开始需求分析: 先检索反欺诈规则与阈值相关的平台规范。",
                        "kb_search", Map.of("query", "反欺诈 规则 阈值 大额交易"));
                case 1 -> tool("补充检索监管合规与数据安全要求。",
                        "kb_search", Map.of("query", "监管 合规 数据安全 消费信贷"));
                case 2 -> tool("依据知识库规范, 沉淀需求规格文档。",
                        "fs_write", Map.of("path", "docs/requirements.md", "content",
                                "# 风控规则引擎需求规格\n\n"
                                + "## 目标\n为消费信贷产品构建反欺诈实时规则引擎, 拦截高风险交易。\n\n"
                                + "## 功能需求\n"
                                + "- FR-1 单笔金额超过 5000 时拦截(R1)\n"
                                + "- FR-2 凌晨 0-4 点且金额超过 2000 时拦截(R2)\n"
                                + "- FR-3 高危设备(EMULATOR/ROOTED)一律拦截(R3)\n"
                                + "- FR-4 境外交易且金额超过 3000 时拦截(R4)\n\n"
                                + "## 非功能需求\n"
                                + "- NFR-1 输入校验: 用户 ID 为空须显式拒绝\n"
                                + "- NFR-2 安全: 禁止硬编码密钥/凭证; 异常不得被静默吞掉\n"
                                + "- NFR-3 质量: 断言式测试覆盖全部规则与边界; 静态扫描零高危发现\n"
                                + "- NFR-4 合规: 规则决策需保留审计理由(reason 字段)\n\n"
                                + "## 验收标准\n"
                                + "编译通过、全部测试通过、代码审查与安全审计无严重问题、"
                                + "风控数据集命中率评估达标后方可发布。"));
                default -> text("需求规格已产出(docs/requirements.md): 4 条规则、输入校验、"
                        + "安全与合规约束、验收标准均已明确, 可进入规则设计阶段。");
            };
        }
    }

    /** 规则设计师: 读取需求 → 检索设计规范 → 产出规则设计文档。 */
    static class DesignerBrain extends StatefulBrain {
        @Override public String agentName() { return "designer"; }

        @Override
        public LlmResponse respond(LlmRequest request) {
            int turn = turnOf(request);
            return switch (turn) {
                case 0 -> tool("读取需求规格, 开始规则设计。",
                        "fs_read", Map.of("path", "docs/requirements.md"));
                case 1 -> tool("检索规则设计最佳实践(阈值标定与命中率评估)。",
                        "kb_search", Map.of("query", "规则设计 阈值 命中率 误杀"));
                case 2 -> tool("产出规则设计文档。",
                        "fs_write", Map.of("path", "docs/rule-design.md", "content",
                                "# 风控规则设计\n\n"
                                + "## 规则集\n"
                                + "| 规则 | 条件 | 动作 | 理由 |\n"
                                + "| R1 | amount > 5000 | BLOCK | 大额交易高风险 |\n"
                                + "| R2 | hour∈[0,4) ∧ amount > 2000 | BLOCK | 凌晨异常时段 |\n"
                                + "| R3 | device ∈ {EMULATOR, ROOTED} | BLOCK | 设备指纹高危 |\n"
                                + "| R4 | country ≠ CN ∧ amount > 3000 | BLOCK | 境外大额需人工复核 |\n\n"
                                + "## 设计决策\n"
                                + "- 规则按优先级 R1→R4 短路求值, 首个命中即返回\n"
                                + "- 每条决策携带 rule + reason, 满足审计与可解释性要求\n"
                                + "- 阈值来源于《反欺诈规则设计手册》, 发布前须在风控数据集上验证命中率\n\n"
                                + "## 技术实现\n"
                                + "Java 17 单类规则引擎, 纯函数 evaluate(), 无外部依赖, 便于编译与测试。"));
                default -> text("规则设计完成(docs/rule-design.md): R1-R4 规则与阈值已标定, "
                        + "决策携带审计理由, 实现方案为无依赖 Java 规则引擎。");
            };
        }
    }
}
