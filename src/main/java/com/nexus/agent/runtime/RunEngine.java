package com.nexus.agent.runtime;

import com.nexus.agent.config.NexusProperties;
import com.nexus.agent.context.ContextManager;
import com.nexus.agent.harness.AgentSpec;
import com.nexus.agent.knowledge.KnowledgeStore;
import com.nexus.agent.llm.LlmGateway;
import com.nexus.agent.llm.LlmTypes;
import com.nexus.agent.llm.LlmTypes.Block;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.Message;
import com.nexus.agent.llm.LlmTypes.StopReason;
import com.nexus.agent.llm.TokenEstimator;
import com.nexus.agent.observability.MetricsRegistry;
import com.nexus.agent.planner.Plan;
import com.nexus.agent.security.PolicyEngine;
import com.nexus.agent.security.Sandbox;
import com.nexus.agent.security.SecretRedactor;
import com.nexus.agent.tools.SqlEngine;
import com.nexus.agent.tools.ToolCallContext;
import com.nexus.agent.tools.ToolRegistry;
import com.nexus.agent.tools.ToolResult;
import com.nexus.agent.tools.ToolSpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Agent Runtime —— 平台自研的 Agent 运行引擎(不依赖任何开源 Agent 框架)。
 *
 * 执行模型(经典 ReAct + 企业级扩展):
 *   1. 组装系统提示(Agent 人设 + 平台约束)与工具集;
 *   2. 调用模型网关(统一协议, 屏蔽 Provider 差异);
 *   3. stop_reason=tool_use → 逐个执行工具(权限策略 → 必要时人工审批门) →
 *      全部结果合并为一条 user 消息回传(与 Messages API 契约一致);
 *   4. 循环直至 end_turn / refusal / max_tokens / 轮次上限;
 *   5. 全链路事件上报(事件溯源) + 上下文预算管理(自动压缩)。
 */
@Component
public class RunEngine {

    private static final Logger log = LoggerFactory.getLogger(RunEngine.class);

    private final LlmGateway gateway;
    private final ToolRegistry tools;
    private final PolicyEngine policy;
    private final Sandbox sandbox;
    private final ContextManager contexts;
    private final KnowledgeStore knowledge;
    private final SqlEngine sql;
    private final MetricsRegistry metrics;
    private final EventHub events;
    private final NexusProperties props;

    public RunEngine(LlmGateway gateway, ToolRegistry tools, PolicyEngine policy, Sandbox sandbox,
                     ContextManager contexts, KnowledgeStore knowledge, SqlEngine sql,
                     MetricsRegistry metrics, EventHub events, NexusProperties props) {
        this.gateway = gateway;
        this.tools = tools;
        this.policy = policy;
        this.sandbox = sandbox;
        this.contexts = contexts;
        this.knowledge = knowledge;
        this.sql = sql;
        this.metrics = metrics;
        this.events = events;
        this.props = props;
    }

    public record TaskResult(String summary, long toolCalls, long tokensIn, long tokensOut) {}

    /** 引擎级异常(供编排层恢复策略处理)。 */
    public static class EngineException extends RuntimeException {
        public enum Reason { CANCELLED, TURN_LIMIT, MODEL_FAILURE }
        public final Reason reason;
        public EngineException(Reason reason, String message) { super(message); this.reason = reason; }
    }

    /**
     * 执行一个 Agent 任务(阻塞式, 在编排层线程池中运行)。
     *
     * @param run   运行记录
     * @param agent Agent 定义
     * @param task  规划任务(可为 null —— 规划/总结阶段的 Leader 调用)
     * @param brief 任务指令(用户消息)
     */
    public TaskResult execute(RunRecord run, AgentSpec agent, Plan.PlanTask task, String brief) {
        String spanId = "task-" + UUID.randomUUID().toString().substring(0, 8);
        String taskId = task == null ? "leader" : task.id();
        RunRecord.AgentActivity activity = run.activity(agent.id());

        if (task != null) {
            RunRecord.TaskState ts = run.task(taskId);
            if (ts != null) {
                ts.status = RunRecord.TaskStatus.RUNNING;
                ts.attempts++;
                ts.startedAt = System.currentTimeMillis();
            }
        }
        run.touch();

        // ---- 消息历史(本任务内) ----
        List<Message> messages = new ArrayList<>();
        messages.add(Message.user(brief));

        String systemPrompt = buildSystemPrompt(agent, run, task);
        long toolCalls = 0, tokensIn = 0, tokensOut = 0;
        String finalText = "";
        StopReason stop = StopReason.END_TURN;
        int maxTurns = props.getRuntime().getMaxTurnsPerAgent();

        for (int turn = 1; turn <= maxTurns; turn++) {
            if (run.state == RunState.CANCELLED) {
                throw new EngineException(EngineException.Reason.CANCELLED, "运行已被取消");
            }

            LlmRequest request = new LlmRequest();
            request.model = agent.model();
            request.system = systemPrompt;
            request.messages = new ArrayList<>(messages);
            request.tools = tools.schemasFor(agent.toolNames());
            request.maxTokens = props.getLlm().getMaxTokensPerTurn();
            request.metadata = Map.of(
                    "agent", agent.id(),
                    "runId", run.id,
                    "task", taskId);

            ContextManager.ContextCheck check = contexts.beforeRequest(run.id, agent.id(), agent.model(), request);
            if (check.compacted()) {
                activity.compactions++;
                events.publish(run, "context.compacted", agent.id(), taskId, spanId, null, Map.of(
                        "tokensUsed", check.tokensUsed(),
                        "windowSize", check.windowSize(),
                        "ratio", Math.round(check.ratio() * 100) / 100.0));
            }
            if (turn > 1) {
                events.publish(run, "context.usage", agent.id(), taskId, spanId, null, Map.of(
                        "tokensUsed", check.tokensUsed(),
                        "windowSize", check.windowSize(),
                        "ratio", Math.round(check.ratio() * 100) / 100.0));
            }

            // ---- 模型调用(经网关: 路由/重试/熔断/降级) ----
            LlmGateway.GatewayResult result = gateway.complete(agent.model(), request);
            LlmTypes.LlmResponse resp = result.response();
            run.gatewayAttempts += result.attempts();
            if (result.degraded()) {
                run.degradedEvents++;
            }
            run.lastModel = result.model();
            run.lastProvider = result.provider();
            activity.turns++;
            activity.tokensIn += resp.usage.inputTokens;
            activity.tokensOut += resp.usage.outputTokens;
            tokensIn += resp.usage.inputTokens;
            tokensOut += resp.usage.outputTokens;

            events.publish(run, "agent.turn", agent.id(), taskId, spanId, null, Map.of(
                    "turn", turn,
                    "model", result.model(),
                    "provider", result.provider(),
                    "inputTokens", resp.usage.inputTokens,
                    "outputTokens", resp.usage.outputTokens,
                    "degraded", result.degraded(),
                    "attempts", result.attempts(),
                    "latencyMs", result.latencyMs()));

            // ---- 文本输出 → 事件流 ----
            String text = resp.text();
            if (!text.isBlank()) {
                events.publish(run, "agent.message", agent.id(), taskId, spanId, null, Map.of(
                        "turn", turn, "text", text));
                finalText = text;
            }
            messages.add(Message.assistant(new ArrayList<>(resp.blocks)));
            stop = resp.stopReason;

            // ---- 工具调用 ----
            if (stop == StopReason.TOOL_USE) {
                List<Block> toolUses = resp.toolUses();
                List<Block> toolResults = new ArrayList<>();
                for (Block tu : toolUses) {
                    ToolResult tr = executeToolCall(run, agent, taskId, spanId, tu);
                    toolCalls++;
                    activity.toolCalls++;
                    if (task != null && run.task(taskId) != null) {
                        run.task(taskId).toolCalls++;
                    }
                    toolResults.add(Block.toolResult(tu.toolUseId, tr.content(), tr.isError()));
                }
                // 全部工具结果合并为一条 user 消息(API 契约: 并行工具调用一次性回传)
                Message toolResultMessage = new Message();
                toolResultMessage.role = LlmTypes.Role.USER;
                toolResultMessage.blocks = toolResults;
                messages.add(toolResultMessage);
            } else {
                break;
            }
        }

        if (stop == StopReason.TOOL_USE) {
            throw new EngineException(EngineException.Reason.TURN_LIMIT,
                    "Agent " + agent.name() + " 超过最大轮次(" + maxTurns + ")");
        }
        if (finalText.isBlank()) {
            finalText = "(Agent 未产出文本输出)";
        }
        contexts.remember(run.id, agent.id(), finalText);
        return new TaskResult(finalText, toolCalls, tokensIn, tokensOut);
    }

    /** 执行单个工具调用: 权限判定 → 审批门 → 沙箱执行 → 审计。 */
    private ToolResult executeToolCall(RunRecord run, AgentSpec agent, String taskId, String spanId, Block tu) {
        long t0 = System.currentTimeMillis();
        ToolSpec spec = tools.get(tu.toolName);
        String toolSpan = spanId + "-t" + UUID.randomUUID().toString().substring(0, 6);

        String redactedInput = SecretRedactor.redact(String.valueOf(tu.toolInput));
        events.publish(run, "tool.call", agent.id(), taskId, toolSpan, spanId, Map.of(
                "tool", tu.toolName,
                "input", redactedInput));

        if (spec == null) {
            ToolResult r = ToolResult.error("未知工具: " + tu.toolName, System.currentTimeMillis() - t0);
            events.publish(run, "tool.result", agent.id(), taskId, toolSpan, spanId, Map.of(
                    "tool", tu.toolName, "ok", false, "error", "未知工具", "latencyMs", System.currentTimeMillis() - t0));
            return r;
        }

        // 权限策略: 高危操作走人工审批门
        if (policy.requiresApproval(spec.risk(), run.approvalMode) && !run.autoApprove) {
            boolean approved = awaitApproval(run, agent, taskId, tu.toolName, redactedInput, toolSpan, spanId);
            if (!approved) {
                ToolResult r = ToolResult.error("人工审批未通过: 操作 " + tu.toolName + " 被拒绝或超时",
                        System.currentTimeMillis() - t0);
                policy.audit(new PolicyEngine.ApprovalRecord(run.id, taskId, agent.name(),
                        tu.toolName, redactedInput, "REJECT", "operator"));
                events.publish(run, "tool.rejected", agent.id(), taskId, toolSpan, spanId, Map.of(
                        "tool", tu.toolName));
                return r;
            }
            policy.audit(new PolicyEngine.ApprovalRecord(run.id, taskId, agent.name(),
                    tu.toolName, redactedInput, "APPROVE", "operator"));
        }

        ToolCallContext ctx = new ToolCallContext(run.id, taskId, agent.id(),
                sandbox.runDir(run.id), knowledge, sql);
        ToolResult result = tools.execute(tu.toolName, ctx, tu.toolInput);
        metrics.incr("tools.calls");
        metrics.recordToolCall();
        metrics.recordLatency(result.latencyMs());
        events.publish(run, "tool.result", agent.id(), taskId, toolSpan, spanId, Map.of(
                "tool", tu.toolName,
                "ok", !result.isError(),
                "latencyMs", result.latencyMs(),
                "content", SecretRedactor.redact(ToolResult.truncate(result.content(), 4000))));
        return result;
    }

    /** 审批门: 发布事件 → 状态置 WAITING_APPROVAL → 阻塞等待决策(超时即拒绝)。 */
    private boolean awaitApproval(RunRecord run, AgentSpec agent, String taskId,
                                  String toolName, String inputDesc, String toolSpan, String spanId) {
        CompletableFuture<Boolean> gate = new CompletableFuture<>();
        run.pendingApproval.set(gate);
        run.pendingApprovalTool = toolName;
        run.pendingApprovalTask = taskId;
        run.pendingApprovalAgent = agent.name();
        run.pendingApprovalDesc = inputDesc;
        run.state = RunState.WAITING_APPROVAL;
        run.touch();
        metrics.incr("approvals.pending");
        events.publish(run, "approval.requested", agent.id(), taskId, toolSpan, spanId, Map.of(
                "tool", toolName,
                "input", inputDesc,
                "taskTitle", run.task(taskId) == null ? "" : run.task(taskId).title));
        try {
            Boolean decision = gate.get(5, TimeUnit.MINUTES);
            return Boolean.TRUE.equals(decision);
        } catch (TimeoutException e) {
            log.warn("审批超时, 自动拒绝: run={} tool={}", run.id, toolName);
            return false;
        } catch (Exception e) {
            return false;
        } finally {
            run.pendingApproval.set(null);
            run.pendingApprovalTool = "";
            run.pendingApprovalDesc = "";
            metrics.add("approvals.pending", -Math.min(metrics.get("approvals.pending"), 1));
            if (run.state == RunState.WAITING_APPROVAL) {
                run.state = RunState.RUNNING;
            }
        }
    }

    /** 系统提示 = Agent 人设 + 平台运行约束。 */
    private String buildSystemPrompt(AgentSpec agent, RunRecord run, Plan.PlanTask task) {
        StringBuilder sb = new StringBuilder(agent.systemPrompt());
        sb.append("\n\n<platform>\n");
        sb.append("你运行在 Nexus Agent 平台的企业级沙箱中。\n");
        sb.append("- 工作目录: 沙箱内相对路径(使用 fs_read/fs_write 读写交付工件)。\n");
        sb.append("- 当前运行: ").append(run.id).append(" / 场景: ").append(run.scenarioName).append("\n");
        if (task != null) {
            sb.append("- 你的任务: ").append(task.title()).append("\n");
            if (!task.dependsOn().isEmpty()) {
                sb.append("- 上游任务已交付的输出摘要已注入你的任务指令。\n");
            }
        }
        sb.append("- 工具调用失败时, 根据错误信息调整后重试; 高危操作需人工审批。\n");
        sb.append("- 输出必须诚实: 未完成的工作要说明, 不编造结果。\n");
        sb.append("</platform>");
        return sb.toString();
    }
}
