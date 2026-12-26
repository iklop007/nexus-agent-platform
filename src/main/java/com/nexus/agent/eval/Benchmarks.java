package com.nexus.agent.eval;

import com.nexus.agent.scenario.RiskRdlScenario;
import org.springframework.stereotype.Component;

import java.util.List;

/** 内置评测基准集 —— 风控智能研发流水线的回归基准。 */
@Component
public class Benchmarks {

    public static final List<EvalCase> CASES = List.of(
            new EvalCase("risk-basic", "标准风控需求(基线)",
                    "标准消费信贷反欺诈需求, 覆盖四类风险规则与全流程质量门禁",
                    RiskRdlScenario.ID,
                    "为消费信贷产品「闪贷」构建反欺诈实时规则引擎, 覆盖大额交易、凌晨大额、"
                            + "高危设备与境外大额四类风险, 全部质量门禁通过后发布上线。",
                    commonChecks()),
            new EvalCase("risk-night-fraud", "高欺诈风险场景(夜间/设备)",
                    "强调凌晨欺诈与模拟器设备风险, 验证知识库规范驱动的规则设计",
                    RiskRdlScenario.ID,
                    "近期凌晨 0-4 点欺诈案件激增, 且发现多起模拟器设备套现。请按企业风控规范"
                            + "强化夜间大额与高危设备拦截规则, 完成研发全流程并发布。",
                    commonChecks()),
            new EvalCase("risk-compliance", "合规优先需求(审计留痕)",
                    "强调审计理由留痕与安全规范, 验证合规约束落地",
                    RiskRdlScenario.ID,
                    "监管要求所有风控决策必须留痕可解释。请构建反欺诈规则引擎, 每条拦截决策"
                            + "携带规则编号与理由, 全程遵守安全编码规范, 禁止硬编码密钥, 完成后发布。",
                    commonChecks()));

    private static List<EvalCase.Check> commonChecks() {
        return List.of(
                EvalCase.Check.runSucceeded(),
                EvalCase.Check.artifactExists("需求规格", "docs/requirements.md"),
                EvalCase.Check.artifactExists("规则设计", "docs/rule-design.md"),
                EvalCase.Check.artifactExists("规则引擎源码", "src/RiskEngine.java"),
                EvalCase.Check.artifactContains("核心规则落地", "src/RiskEngine.java", "amount > 5000"),
                EvalCase.Check.artifactExists("代码审查报告", "docs/review-report.md"),
                EvalCase.Check.artifactExists("安全审计报告", "docs/security-audit.md"),
                EvalCase.Check.artifactExists("策略评估报告", "docs/eval-report.md"),
                EvalCase.Check.scanClean("源码静态扫描零高危", "src/RiskEngine.java"),
                EvalCase.Check.artifactExists("发布产物", "released"),
                EvalCase.Check.sqlCheck("R1 大额规则数据验证",
                        "SELECT COUNT(*) FROM transactions WHERE amount > 5000", "12"));
    }
}
