package com.nexus.agent.runtime;

import com.nexus.agent.planner.Plan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Run 记录 —— 一次运行的全部可变状态(内存主副本, 事件 JSONL 为持久化副本)。
 */
public class RunRecord {

    public enum TaskStatus { PENDING, RUNNING, SUCCEEDED, FAILED }

    public static final class TaskState {
        public String id;
        public String title;
        public String agent;
        public boolean approvalGate;
        public List<String> dependsOn = List.of();
        public volatile TaskStatus status = TaskStatus.PENDING;
        public volatile int attempts = 0;
        public volatile long toolCalls = 0;
        public volatile long tokensIn = 0;
        public volatile long tokensOut = 0;
        public volatile long startedAt;
        public volatile long finishedAt;
        public volatile String output = "";
        public volatile String error = "";
    }

    public static final class AgentActivity {
        public long turns;
        public long toolCalls;
        public long tokensIn;
        public long tokensOut;
        public long compactions;
    }

    public final String id;
    public final String scenarioId;
    public final String scenarioName;
    public final String requirement;
    public final String approvalMode;
    public final boolean autoApprove;

    public volatile RunState state = RunState.CREATED;
    public volatile long createdAt = System.currentTimeMillis();
    public volatile long updatedAt = createdAt;
    public volatile long startedAt;
    public volatile long finishedAt;

    public volatile Plan plan;
    public final Map<String, TaskState> tasks = java.util.Collections.synchronizedMap(new LinkedHashMap<>());
    public final Map<String, AgentActivity> agents = java.util.Collections.synchronizedMap(new LinkedHashMap<>());

    public final List<RunEvent> events = java.util.Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong seq = new AtomicLong();

    public volatile String summary = "";
    public volatile String error = "";
    public volatile List<String> artifacts = List.of();

    // 模型网关统计
    public volatile long gatewayAttempts = 0;
    public volatile long degradedEvents = 0;
    public volatile String lastModel = "";
    public volatile String lastProvider = "";

    // 人工审批门: 正在等待决策的工具调用
    public final AtomicReference<CompletableFuture<Boolean>> pendingApproval = new AtomicReference<>();
    public volatile String pendingApprovalTool = "";
    public volatile String pendingApprovalTask = "";
    public volatile String pendingApprovalAgent = "";
    public volatile String pendingApprovalDesc = "";

    public RunRecord(String id, String scenarioId, String scenarioName, String requirement,
                     String approvalMode, boolean autoApprove) {
        this.id = id;
        this.scenarioId = scenarioId;
        this.scenarioName = scenarioName;
        this.requirement = requirement;
        this.approvalMode = approvalMode;
        this.autoApprove = autoApprove;
    }

    public long nextSeq() { return seq.incrementAndGet(); }

    public AgentActivity activity(String agent) {
        return agents.computeIfAbsent(agent, k -> new AgentActivity());
    }

    public void touch() { updatedAt = System.currentTimeMillis(); }

    public TaskState task(String taskId) {
        return tasks.get(taskId);
    }

    public Map<String, Object> toView() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("scenarioId", scenarioId);
        m.put("scenarioName", scenarioName);
        m.put("requirement", requirement);
        m.put("state", state.name());
        m.put("approvalMode", approvalMode);
        m.put("createdAt", createdAt);
        m.put("updatedAt", updatedAt);
        m.put("startedAt", startedAt);
        m.put("finishedAt", finishedAt);
        m.put("durationMs", (finishedAt > 0 ? finishedAt : System.currentTimeMillis()) - createdAt);
        m.put("summary", summary);
        m.put("error", error);
        m.put("artifacts", artifacts);
        m.put("gatewayAttempts", gatewayAttempts);
        m.put("degradedEvents", degradedEvents);
        m.put("lastModel", lastModel);
        m.put("lastProvider", lastProvider);
        m.put("pendingApprovalTool", pendingApprovalTool);
        m.put("pendingApprovalTask", pendingApprovalTask);
        m.put("pendingApprovalAgent", pendingApprovalAgent);
        m.put("pendingApprovalDesc", pendingApprovalDesc);
        if (plan != null) {
            m.put("planTitle", plan.title());
            m.put("planSummary", plan.summary());
        }
        List<Map<String, Object>> taskViews = new ArrayList<>();
        synchronized (tasks) {
            for (TaskState t : tasks.values()) {
                Map<String, Object> tv = new LinkedHashMap<>();
                tv.put("id", t.id);
                tv.put("title", t.title);
                tv.put("agent", t.agent);
                tv.put("approvalGate", t.approvalGate);
                tv.put("dependsOn", t.dependsOn);
                tv.put("status", t.status.name());
                tv.put("attempts", t.attempts);
                tv.put("toolCalls", t.toolCalls);
                tv.put("tokens", t.tokensIn + t.tokensOut);
                tv.put("startedAt", t.startedAt);
                tv.put("finishedAt", t.finishedAt);
                tv.put("durationMs", t.finishedAt > 0 ? t.finishedAt - t.startedAt : 0);
                tv.put("output", t.output);
                tv.put("error", t.error);
                taskViews.add(tv);
            }
        }
        m.put("tasks", taskViews);
        List<Map<String, Object>> agentViews = new ArrayList<>();
        synchronized (agents) {
            for (Map.Entry<String, AgentActivity> e : agents.entrySet()) {
                Map<String, Object> av = new LinkedHashMap<>();
                av.put("agent", e.getKey());
                av.put("turns", e.getValue().turns);
                av.put("toolCalls", e.getValue().toolCalls);
                av.put("tokens", e.getValue().tokensIn + e.getValue().tokensOut);
                av.put("compactions", e.getValue().compactions);
                agentViews.add(av);
            }
        }
        m.put("agents", agentViews);
        return m;
    }
}
