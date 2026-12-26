package com.nexus.agent.scenario;

import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;

import java.util.Map;

/**
 * 架构师(Leader)确定性大脑 —— 三个工作模式:
 *  leader  : 规划阶段(写计划文档 + 任务分解陈述)
 *  summary : 总结阶段(并行读取多份交付报告 —— 演示并行工具调用 —— 汇总交付总结)
 *  replan  : 恢复阶段(基于失败上下文给出重规划决策)
 */
public class ArchitectBrain extends StatefulBrain {

    @Override
    public String agentName() { return "architect"; }

    @Override
    public LlmResponse respond(LlmRequest request) {
        String task = request.metadata.getOrDefault("task", "leader");
        int turn = turnOf(request);
        return switch (task) {
            case "leader" -> plan(request, turn);
            case "summary" -> summary(request, turn);
            case "replan" -> replan(request, turn);
            default -> text("(架构师默认响应)");
        };
    }

    private LlmResponse plan(LlmRequest request, int turn) {
        return switch (turn) {
            case 0 -> tool(
                    "收到风控研发需求。我先检索平台规范, 制定研发计划并分解任务。",
                    "fs_write",
                    Map.of("path", "docs/plan.md", "content", String.format(
                            "# 风控智能研发计划\n\n- 阶段一 需求分析: 检索反欺诈规范与监管要求, 产出需求规格\n- 阶段二 规则设计: 基于需求与知识库设计规则与阈值\n- 阶段三 代码实现: 实现 Java 规则引擎并静态扫描自检\n- 阶段四 质量门禁: 代码审查 ∥ 安全审计 ∥ 测试验证(并行)\n- 阶段五 策略评估: 基于风控数据集验证规则命中率\n- 阶段六 规则发布: 经人工审批后发布(高危操作)\n\n需求摘要: %s", request.messages.get(0).blocks.get(0).text)));
            default -> text(
                    "计划已生成并写入 docs/plan.md。任务分解如下:\n"
                    + "1) 需求分析 → 2) 规则设计 → 3) 代码实现 → 4) 代码审查/安全审计/测试验证(并行) "
                    + "→ 5) 风控策略评估 → 6) 规则发布(人工审批门)。\n"
                    + "各任务已按依赖拓扑交给对应专业 Agent 并行/串行执行。");
        };
    }

    private LlmResponse summary(LlmRequest request, int turn) {
        switch (turn) {
            case 0:
                // 并行读取多份交付报告(一次响应多个工具调用)
                return tools("全部研发任务已完成, 并行读取交付报告进行汇总。",
                        "fs_read", Map.of("path", "docs/review-report.md"),
                        "fs_read", Map.of("path", "docs/eval-report.md"));
            case 1:
                return tools("继续读取其余交付物。",
                        "fs_read", Map.of("path", "docs/requirements.md"),
                        "fs_read", Map.of("path", "docs/security-audit.md"));
            default: {
                String results = lastToolResults(request);
                String reviewOk = results.contains("无严重问题") ? "代码审查通过" : "代码审查完成";
                String auditOk = results.contains("0 个发现") ? "安全审计零发现" : "安全审计完成";
                return text("## 交付总结\n\n本次风控智能研发流水线全链路交付完成:\n"
                        + "- 需求规格、规则设计、代码实现均已归档至沙箱\n"
                        + "- 代码质量: " + reviewOk + "; 安全: " + auditOk + "\n"
                        + "- 规则引擎已通过真实编译与测试, 策略评估完成(见 docs/eval-report.md)\n"
                        + "- 规则发布已通过人工审批门完成\n"
                        + "交付物可下载审计, 完整事件日志已由平台事件溯源归档。");
            }
        }
    }

    private LlmResponse replan(LlmRequest request, int turn) {
        return text("重规划决策: 保留已完成任务成果, 对失败任务采用"
                + "「重新检索规范 → 降低步骤粒度 → 分步验证」策略, 并复用沙箱中已有的"
                + "需求规格与设计文档, 避免重复工作。现在指示执行 Agent 按新策略重试。");
    }
}
