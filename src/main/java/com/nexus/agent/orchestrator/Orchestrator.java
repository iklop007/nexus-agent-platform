package com.nexus.agent.orchestrator;

import com.nexus.agent.harness.AgentRegistry;
import com.nexus.agent.harness.AgentSpec;
import com.nexus.agent.observability.MetricsRegistry;
import com.nexus.agent.planner.Plan;
import com.nexus.agent.runtime.EventHub;
import com.nexus.agent.runtime.RunEngine;
import com.nexus.agent.runtime.RunRecord;
import com.nexus.agent.runtime.RunState;
import com.nexus.agent.runtime.RunStore;
import com.nexus.agent.scenario.ScenarioSpec;
import com.nexus.agent.security.Sandbox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * 多Agent编排器 —— Leader-Worker 协作图执行引擎:
 *
 *   规划阶段: Leader Agent 依据需求与场景模板生成/定制 Plan(任务分解);
 *   执行阶段: 按依赖关系拓扑调度, 无依赖任务并行执行(线程池);
 *            下游任务 brief 注入上游交付摘要(Agent 间交接);
 *   恢复策略: 任务失败 → 重试一次 → 仍失败则触发 REPLAN(Leader 基于失败上下文重规划)
 *             → 再失败则运行失败并归档错误;
 *   总结阶段: Leader 汇总全部交付物生成最终报告。
 */
@Component
public class Orchestrator {

    private static final Logger log = LoggerFactory.getLogger(Orchestrator.class);

    private final AgentRegistry agents;
    private final RunStore store;
    private final EventHub events;
    private final RunEngine engine;
    private final MetricsRegistry metrics;
    private final Sandbox sandbox;
    private final Executor executor;

    public Orchestrator(AgentRegistry agents, RunStore store, EventHub events, RunEngine engine,
                        MetricsRegistry metrics, Sandbox sandbox,
                        @Qualifier("agentExecutor") Executor executor) {
        this.agents = agents;
        this.store = store;
        this.events = events;
        this.engine = engine;
        this.metrics = metrics;
        this.sandbox = sandbox;
        this.executor = executor;
    }

    /** 创建并异步启动一次运行(立即返回 runId)。 */
    public String start(ScenarioSpec scenario, String requirement, String approvalMode, boolean autoApprove) {
        RunRecord run = new RunRecord("run-" + UUID.randomUUID().toString().substring(0, 8),
                scenario.id(), scenario.name(), requirement, approvalMode, autoApprove);
        run.state = RunState.CREATED;
        store.create(run);
        metrics.incr("runs.started");
        metrics.add("runs.running", 1);
        metrics.recordRunEvent(MetricsRegistry.RunEventType.STARTED);
        events.publish(run, "run.created", "platform", null, "run", null, Map.of(
                "scenario", scenario.name(), "requirement", requirement,
                "approvalMode", approvalMode, "autoApprove", autoApprove));
        executor.execute(() -> execute(run, scenario, requirement));
        return run.id;
    }

    private void execute(RunRecord run, ScenarioSpec scenario, String requirement) {
        try {
            run.state = RunState.RUNNING;
            run.startedAt = System.currentTimeMillis();
            run.touch();
            events.publish(run, "run.started", "platform", null, "run", null, Map.of());

            AgentSpec leader = agents.get(scenario.leaderAgentId());

            // ---- 1. 规划阶段: Leader 生成计划(场景模板 + 需求定制) ----
            events.publish(run, "plan.generating", leader.id(), "leader", "plan", "run", Map.of());
            RunEngine.TaskResult planResult = engine.execute(run, leader, null,
                    scenario.buildEntryPrompt(requirement));
            Plan plan = scenario.planTemplate();
            run.plan = plan;
            for (Plan.PlanTask t : plan.tasks()) {
                RunRecord.TaskState ts = new RunRecord.TaskState();
                ts.id = t.id();
                ts.title = t.title();
                ts.agent = t.agent();
                ts.approvalGate = t.approvalGate();
                ts.dependsOn = t.dependsOn();
                run.tasks.put(t.id(), ts);
            }
            events.publish(run, "plan.generated", leader.id(), "leader", "plan", "run", Map.of(
                    "title", plan.title(),
                    "summary", planResult.summary(),
                    "tasks", plan.tasks().stream().map(t -> Map.of(
                            "id", t.id(), "title", t.title(), "agent", t.agent(),
                            "dependsOn", t.dependsOn(), "approvalGate", t.approvalGate())).toList()));

            // ---- 2. 执行阶段: 拓扑调度 + 并行 + 恢复 ----
            Deque<Plan.PlanTask> queue = new ArrayDeque<>(plan.tasks());
            int replans = 0;
            while (!queue.isEmpty()) {
                if (run.state == RunState.CANCELLED) return;
                // 可执行任务: 依赖全部成功
                List<Plan.PlanTask> ready = new ArrayList<>();
                for (Plan.PlanTask t : new ArrayList<>(queue)) {
                    if (depsDone(run, t)) ready.add(t);
                }
                if (ready.isEmpty()) {
                    // 依赖永远无法满足(理论不可达, 防御)
                    fail(run, "任务依赖状态不一致, 编排中止");
                    return;
                }
                // 并行执行同波次任务
                Map<String, CompletableFuture<RunEngine.TaskResult>> futures = new LinkedHashMap<>();
                for (Plan.PlanTask t : ready) {
                    queue.remove(t);
                    futures.put(t.id(), CompletableFuture.supplyAsync(
                            () -> runTaskSafely(run, scenario, t, requirement), executor));
                }
                for (Map.Entry<String, CompletableFuture<RunEngine.TaskResult>> e : futures.entrySet()) {
                    e.getValue().join();
                }
                // 波次内失败 → 恢复级联: 重试 → REPLAN → 放弃
                for (Plan.PlanTask t : ready) {
                    RunRecord.TaskState ts = run.task(t.id());
                    if (ts.status != RunRecord.TaskStatus.FAILED) continue;
                    if (!recover(run, scenario, leader, t, requirement, replans)) {
                        fail(run, "任务「" + t.title() + "」恢复失败, 运行终止");
                        return;
                    }
                    replans++;
                }
            }
            if (run.state == RunState.CANCELLED) return;

            // ---- 3. 总结阶段: Leader 汇总交付物 ----
            events.publish(run, "summary.generating", leader.id(), "leader", "summary", "run", Map.of());
            String brief = buildSummaryBrief(run, requirement);
            RunEngine.TaskResult summaryResult = engine.execute(run, leader, null, brief);
            run.summary = summaryResult.summary();

            succeed(run);
        } catch (RunEngine.EngineException e) {
            if (e.reason == RunEngine.EngineException.Reason.CANCELLED) {
                finishCancelled(run);
            } else {
                fail(run, e.getMessage());
            }
        } catch (Exception e) {
            log.error("运行 {} 异常终止", run.id, e);
            fail(run, "平台异常: " + e.getMessage());
        }
    }

    /** 任务执行(带事件与状态回写)。失败时标记 FAILED 并返回 null, 不向上抛。 */
    private RunEngine.TaskResult runTaskSafely(RunRecord run, ScenarioSpec scenario,
                                               Plan.PlanTask task, String requirement) {
        AgentSpec agent = agents.get(task.agent());
        String taskSpan = "task-" + task.id();
        RunRecord.TaskState ts = run.task(task.id());
        events.publish(run, "task.started", agent.id(), task.id(), taskSpan, "run", Map.of(
                "title", task.title(), "attempt", ts == null ? 1 : ts.attempts + 1));

        try {
            String brief = buildTaskBrief(run, task, requirement);
            RunEngine.TaskResult result = engine.execute(run, agent, task, brief);

            ts = run.task(task.id());
            ts.status = RunRecord.TaskStatus.SUCCEEDED;
            ts.finishedAt = System.currentTimeMillis();
            ts.output = result.summary();
            ts.tokensIn = result.tokensIn();
            ts.tokensOut = result.tokensOut();
            run.touch();
            events.publish(run, "task.completed", agent.id(), task.id(), taskSpan, "run", Map.of(
                    "title", task.title(),
                    "toolCalls", result.toolCalls(),
                    "tokens", result.tokensIn() + result.tokensOut(),
                    "summary", result.summary()));
            return result;
        } catch (Exception e) {
            ts = run.task(task.id());
            ts.status = RunRecord.TaskStatus.FAILED;
            ts.finishedAt = System.currentTimeMillis();
            ts.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            run.touch();
            events.publish(run, "task.failed", agent.id(), task.id(), taskSpan, "run", Map.of(
                    "title", task.title(), "reason", ts.error));
            return null;
        }
    }

    /** 恢复级联: 第1次失败 → 重试; 第2次 → REPLAN(Leader 重规划); 之后 → 放弃。 */
    private boolean recover(RunRecord run, ScenarioSpec scenario, AgentSpec leader,
                            Plan.PlanTask task, String requirement, int replans) {
        RunRecord.TaskState ts = run.task(task.id());
        if (ts.attempts < 2) {
            // 首次失败 → 直接重试
            events.publish(run, "task.retry", task.agent(), task.id(), "recover", "run", Map.of(
                    "title", task.title(), "reason", ts.error, "attempt", ts.attempts + 1));
            runTaskSafely(run, scenario, task, requirement);
            return run.task(task.id()).status == RunRecord.TaskStatus.SUCCEEDED;
        }
        if (replans < 2) {
            // 重试仍失败 → REPLAN: Leader 基于失败上下文重规划
            events.publish(run, "recovery.replan", leader.id(), "leader", "replan", "run", Map.of(
                    "failedTask", task.title(), "reason", ts.error));
            String brief = "任务「" + task.title() + "」执行失败: " + ts.error + "\n"
                    + "请重新规划该任务的执行策略, 并给出调整后的具体步骤。\n"
                    + "原始需求: " + requirement;
            RunEngine.TaskResult replanResult = engine.execute(run, leader, null, brief);
            events.publish(run, "recovery.replanned", leader.id(), "leader", "replan", "run", Map.of(
                    "decision", replanResult.summary()));
            ts.error = "";
            ts.status = RunRecord.TaskStatus.PENDING;
            runTaskSafely(run, scenario, task, requirement);
            return run.task(task.id()).status == RunRecord.TaskStatus.SUCCEEDED;
        }
        return false;
    }

    private boolean depsDone(RunRecord run, Plan.PlanTask t) {
        for (String dep : t.dependsOn()) {
            RunRecord.TaskState dts = run.task(dep);
            if (dts == null || dts.status != RunRecord.TaskStatus.SUCCEEDED) return false;
        }
        return true;
    }

    private Plan.PlanTask findBlockedByFailure(RunRecord run, Deque<Plan.PlanTask> queue) {
        return queue.stream()
                .filter(t -> t.dependsOn().stream().anyMatch(d -> {
                    RunRecord.TaskState dts = run.task(d);
                    return dts != null && dts.status == RunRecord.TaskStatus.FAILED;
                }))
                .findFirst()
                .orElseGet(() -> queue.stream().max(Comparator.comparing(t -> t.id())).orElse(null));
    }

    /** 任务 brief = 场景模板 brief + 上游交付摘要(Agent 交接)。 */
    private String buildTaskBrief(RunRecord run, Plan.PlanTask task, String requirement) {
        StringBuilder sb = new StringBuilder(task.brief());
        sb.append("\n\n<requirement>").append(requirement).append("</requirement>");
        if (!task.dependsOn().isEmpty()) {
            sb.append("\n\n<upstream_outputs>");
            for (String dep : task.dependsOn()) {
                RunRecord.TaskState dts = run.task(dep);
                if (dts != null && dts.status == RunRecord.TaskStatus.SUCCEEDED) {
                    String out = dts.output.length() > 500 ? dts.output.substring(0, 500) + "…" : dts.output;
                    sb.append("\n[").append(dts.title).append("] ").append(out);
                }
            }
            sb.append("\n</upstream_outputs>");
        }
        return sb.toString();
    }

    private String buildSummaryBrief(RunRecord run, String requirement) {
        StringBuilder sb = new StringBuilder();
        sb.append("全部研发任务已完成。请汇总本次交付, 生成最终交付总结:\n");
        sb.append("原始需求: ").append(requirement).append("\n\n");
        List<String> artifacts = listArtifacts(run);
        if (!artifacts.isEmpty()) {
            sb.append("沙箱交付物清单:\n");
            for (String a : artifacts) sb.append("- ").append(a).append("\n");
        }
        synchronized (run.tasks) {
            for (RunRecord.TaskState t : run.tasks.values()) {
                String out = t.output.length() > 300 ? t.output.substring(0, 300) + "…" : t.output;
                sb.append("\n[").append(t.title).append("] ").append(out);
            }
        }
        return sb.toString();
    }

    private List<String> listArtifacts(RunRecord run) {
        try {
            Path dir = sandbox.runDir(run.id);
            if (!Files.exists(dir)) return List.of();
            try (var stream = Files.walk(dir)) {
                List<String> files = stream.filter(Files::isRegularFile)
                        .map(p -> dir.relativize(p).toString())
                        .sorted()
                        .toList();
                run.artifacts = files;
                return files;
            }
        } catch (IOException e) {
            return List.of();
        }
    }

    private void succeed(RunRecord run) {
        run.state = RunState.SUCCEEDED;
        run.finishedAt = System.currentTimeMillis();
        run.artifacts = listArtifacts(run);
        run.touch();
        metrics.add("runs.running", -Math.min(metrics.get("runs.running"), 1));
        metrics.incr("runs.succeeded");
        metrics.recordRunEvent(MetricsRegistry.RunEventType.SUCCESS);
        events.publish(run, "run.succeeded", "platform", null, "run", null, Map.of(
                "durationMs", run.finishedAt - run.startedAt,
                "artifacts", run.artifacts,
                "summary", run.summary));
        store.persistMeta(run);
    }

    private void fail(RunRecord run, String reason) {
        run.state = RunState.FAILED;
        run.error = reason;
        run.finishedAt = System.currentTimeMillis();
        run.artifacts = listArtifacts(run);
        run.touch();
        metrics.add("runs.running", -Math.min(metrics.get("runs.running"), 1));
        metrics.incr("runs.failed");
        metrics.recordRunEvent(MetricsRegistry.RunEventType.FAILURE);
        events.publish(run, "run.failed", "platform", null, "run", null, Map.of(
                "reason", reason));
        store.persistMeta(run);
    }

    private void finishCancelled(RunRecord run) {
        run.state = RunState.CANCELLED;
        run.finishedAt = System.currentTimeMillis();
        run.touch();
        metrics.add("runs.running", -Math.min(metrics.get("runs.running"), 1));
        events.publish(run, "run.cancelled", "platform", null, "run", null, Map.of());
        store.persistMeta(run);
    }

    /** 取消运行: 置状态 + 释放审批门。 */
    public void cancel(RunRecord run) {
        run.state = RunState.CANCELLED;
        run.touch();
        var gate = run.pendingApproval.getAndSet(null);
        if (gate != null) gate.complete(false);
    }

    /** 人工审批决策。 */
    public boolean approve(RunRecord run, boolean decision) {
        var gate = run.pendingApproval.get();
        if (gate == null) return false;
        return gate.complete(decision);
    }
}
