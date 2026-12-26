package com.nexus.agent.scenario;

import com.nexus.agent.harness.AgentRegistry;
import com.nexus.agent.harness.AgentSpec;
import com.nexus.agent.llm.BrainRouter;
import com.nexus.agent.planner.Plan;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 金融风控智能研发流水线 —— 平台旗舰演示场景。
 * 8 个专业 Agent + Leader, 覆盖: 需求分析 → 规则设计 → 代码实现(真实编译/测试/自修复)
 * → 代码审查 ∥ 安全审计 ∥ 测试验证(并行) → 风控策略评估(真实 SQL) → 规则发布(人工审批门)。
 */
@Component
public class RiskRdlScenario {

    public static final String ID = "risk-rdl";

    private final ScenarioSpec spec;

    public RiskRdlScenario(AgentRegistry registry, BrainRouter brains, ScenarioRegistry scenarios) {
        // ---- Agent 定义(最小权限: 每个 Agent 只授予职责所需工具) ----
        AgentSpec architect = AgentSpec.builder("architect", "架构师")
                .roleTitle("Leader · 规划与决策")
                .model("claude-opus-5")
                .tools("fs_read", "fs_write", "kb_search")
                .description("负责任务规划、并行编排决策、异常重规划与最终交付总结")
                .systemPrompt("你是资深风控研发架构师(Leader)。负责任务规划与分解、"
                        + "关键决策、失败重规划与最终交付总结。你分配任务给专业 Agent, 不亲自动手编码。")
                .build();
        AgentSpec analyst = AgentSpec.builder("analyst", "需求分析师")
                .roleTitle("需求分析")
                .model("claude-sonnet-5")
                .tools("kb_search", "fs_read", "fs_write", "sql_query")
                .description("检索规范与监管要求, 产出需求规格文档")
                .systemPrompt("你是风控需求分析师。先检索企业知识库中的规范与监管要求, "
                        + "再产出结构化的需求规格文档(功能/非功能/验收标准)。")
                .build();
        AgentSpec designer = AgentSpec.builder("designer", "规则设计师")
                .roleTitle("规则设计")
                .model("claude-sonnet-5")
                .tools("fs_read", "kb_search", "fs_write")
                .description("基于需求与知识库设计规则集与阈值")
                .systemPrompt("你是风控规则设计师。基于需求规格与知识库最佳实践, "
                        + "设计规则集、阈值与实现方案, 产出规则设计文档。")
                .build();
        AgentSpec coder = AgentSpec.builder("coder", "代码实现工程师")
                .roleTitle("代码实现")
                .model("claude-sonnet-5")
                .tools("fs_read", "fs_write", "code_scan", "java_test", "deploy_release")
                .description("实现 Java 规则引擎, 静态扫描自检修复, 编译测试验证, 执行发布")
                .systemPrompt("你是资深 Java 工程师。实现风控规则引擎并用 code_scan 自检、"
                        + "java_test 真机验证; 发现问题立即修复。发布操作需经人工审批。")
                .build();
        AgentSpec reviewer = AgentSpec.builder("reviewer", "代码审查专家")
                .roleTitle("代码审查")
                .model("claude-sonnet-5")
                .tools("fs_read", "code_scan", "fs_write")
                .description("审查实现质量与设计一致性, 出具审查报告")
                .systemPrompt("你是资深代码审查专家。审查代码的正确性、异常处理与设计一致性, "
                        + "用 code_scan 复核, 出具结构化审查报告。")
                .build();
        AgentSpec auditor = AgentSpec.builder("auditor", "安全审计专家")
                .roleTitle("安全审计")
                .model("claude-sonnet-5")
                .tools("fs_read", "code_scan", "kb_search", "fs_write")
                .description("执行安全静态扫描并对照安全规范, 出具审计报告")
                .systemPrompt("你是应用安全审计专家。执行安全静态扫描(密钥/SQL注入/异常处理), "
                        + "对照企业安全编码规范, 出具审计报告。")
                .build();
        AgentSpec tester = AgentSpec.builder("tester", "测试工程师")
                .roleTitle("测试验证")
                .model("claude-sonnet-5")
                .tools("fs_read", "fs_write", "java_test")
                .description("编写断言式测试并真实编译运行, 汇报结果")
                .systemPrompt("你是测试工程师。编写断言式测试覆盖全部规则与边界, "
                        + "用 java_test 真实编译运行, 如实汇报结果。")
                .build();
        AgentSpec strategist = AgentSpec.builder("strategist", "风控策略评估师")
                .roleTitle("策略评估")
                .model("claude-sonnet-5")
                .tools("sql_query", "fs_read", "fs_write")
                .description("在风控数据集上验证规则命中率与精准率, 出具评估报告")
                .systemPrompt("你是风控策略评估师。用 sql_query 在风控数据集上验证规则命中率"
                        + "与精准率, 将真实数字写入评估报告并给出发布建议。")
                .build();

        registry.register(architect);
        registry.register(analyst);
        registry.register(designer);
        registry.register(coder);
        registry.register(reviewer);
        registry.register(auditor);
        registry.register(tester);
        registry.register(strategist);

        // ---- 规划模板(Leader 定制化; 真实模式由大模型动态生成同构规划) ----
        Plan plan = new Plan("风控规则引擎智能研发",
                "需求分析 → 规则设计 → 代码实现 → 质量门禁(审查/审计/测试并行) → 策略评估 → 人工审批发布",
                List.of(
                        new Plan.PlanTask("req-analysis", "需求分析", "analyst",
                                "检索企业知识库中的反欺诈规范与监管合规要求, 产出需求规格文档 docs/requirements.md"
                                        + "(功能需求/非功能需求/验收标准)。",
                                List.of(), false),
                        new Plan.PlanTask("rule-design", "规则设计", "designer",
                                "读取需求规格 docs/requirements.md, 检索规则设计最佳实践, "
                                        + "产出规则设计文档 docs/rule-design.md(规则集/阈值/实现方案)。",
                                List.of("req-analysis"), false),
                        new Plan.PlanTask("code-impl", "代码实现", "coder",
                                "依据规则设计实现 Java 规则引擎 src/RiskEngine.java; 用 code_scan 静态扫描自检, "
                                        + "修复发现的问题后复扫; 用 java_test 编译并运行验证。",
                                List.of("rule-design"), false),
                        new Plan.PlanTask("code-review", "代码审查", "reviewer",
                                "审查 src/RiskEngine.java 的正确性、异常处理与设计一致性, "
                                        + "出具审查报告 docs/review-report.md。",
                                List.of("code-impl"), false),
                        new Plan.PlanTask("security-audit", "安全审计", "auditor",
                                "对 src/RiskEngine.java 执行安全静态扫描并对照安全编码规范, "
                                        + "出具安全审计报告 docs/security-audit.md。",
                                List.of("code-impl"), false),
                        new Plan.PlanTask("test-verification", "测试验证", "tester",
                                "编写断言式测试 src/RiskEngineTest.java 覆盖全部规则与边界, "
                                        + "编译运行并如实汇报结果。",
                                List.of("code-impl"), false),
                        new Plan.PlanTask("risk-evaluation", "策略评估", "strategist",
                                "在风控数据集上执行 SQL 查询, 验证规则命中率与精准率, "
                                        + "出具评估报告 docs/eval-report.md。",
                                List.of("test-verification"), false),
                        new Plan.PlanTask("rule-publish", "规则发布", "coder",
                                "全部质量门禁已通过, 调用 deploy_release 将 src 发布至 released 目录。"
                                        + "高危操作, 需人工审批。",
                                List.of("code-review", "security-audit", "test-verification", "risk-evaluation"),
                                true)));

        spec = new ScenarioSpec(ID, "金融风控智能研发流水线",
                "多Agent协作完成消费信贷反欺诈规则引擎的 需求分析→设计→编码→审查→安全审计→测试→策略评估→审批发布 全流程, "
                        + "生成的代码被真实编译与测试。",
                "金融 · 风控",
                List.of(architect, analyst, designer, coder, reviewer, auditor, tester, strategist),
                "architect", plan,
                "你是本次风控智能研发的架构师(Leader)。\n"
                        + "业务需求: {{requirement}}\n"
                        + "请检索平台规范, 规划研发流程, 完成 Plan-Task 任务分解与陈述。");

        scenarios.register(spec);

        // ---- 确定性大脑注册(演示/评测/降级兜底) ----
        brains.register(new ArchitectBrain());
        brains.register(new AnalysisBrains.AnalystBrain());
        brains.register(new AnalysisBrains.DesignerBrain());
        brains.register(new DevBrains.CoderBrain());
        brains.register(new DevBrains.ReviewerBrain());
        brains.register(new DevBrains.AuditorBrain());
        brains.register(new DevBrains.TesterBrain());
        brains.register(new StrategistBrain());
    }

    public ScenarioSpec spec() {
        return spec;
    }
}
