package com.nexus.agent.planner;

import java.util.List;

/**
 * 任务规划产物 —— Plan-Task 分解。
 *  - dependsOn: 任务依赖, 拓扑排序后无依赖任务可并行执行;
 *  - approvalGate: 该任务包含需人工审批的操作(如规则上线)。
 * 演示场景使用场景模板 + Leader Agent 定制化的确定性规划;
 * 真实模式 Leader 为大模型, 规划产物同构(平台对规划器实现无感知)。
 */
public record Plan(String title, String summary, List<PlanTask> tasks) {

    public record PlanTask(
            String id,
            String title,
            String agent,
            String brief,
            List<String> dependsOn,
            boolean approvalGate) {}
}
