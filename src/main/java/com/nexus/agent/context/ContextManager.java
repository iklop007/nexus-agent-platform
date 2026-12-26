package com.nexus.agent.context;

import com.nexus.agent.config.NexusProperties;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.Message;
import com.nexus.agent.llm.TokenEstimator;
import com.nexus.agent.model.ModelRegistry;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 上下文管理 —— 每个 (run, agent) 一份上下文状态:
 *  - 预算追踪: 按模型上下文窗口(从模型目录读取)计算占用比;
 *  - 自动压缩: 超过压缩阈值时保留首条用户消息与最近 K 轮, 中间替换为摘要标记(事件溯源可审计);
 *  - 状态记忆: 维护最近摘要, 供压缩与新任务 brief 注入。
 */
@Component
public class ContextManager {

    public static final class State {
        public long tokensUsed;
        public long windowSize;
        public int compactions;
        public String lastSummary = "";
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final NexusProperties props;
    private final ModelRegistry models;

    public ContextManager(NexusProperties props, ModelRegistry models) {
        this.props = props;
        this.models = models;
    }

    private State state(String runId, String agent) {
        return states.computeIfAbsent(runId + "::" + agent, k -> {
            State s = new State();
            s.windowSize = 200_000;
            return s;
        });
    }

    public State snapshot(String runId, String agent) {
        return state(runId, agent);
    }

    /**
     * 每次模型请求前调用:
     *  - 若占用超过压缩阈值 → 裁剪消息历史(保留首条 + 最近 max(2, 25%) 条), 注入摘要占位;
     *  - 返回本次请求的预算检查结果(供事件上报与前端上下文仪表)。
     */
    public ContextCheck beforeRequest(String runId, String agent, String model, LlmRequest request) {
        State s = state(runId, agent);
        ModelRegistry.ModelCard card = models.get(model);
        if (card != null) s.windowSize = card.contextWindow();

        long estimated = TokenEstimator.estimateRequest(request);
        long ratioDenom = Math.max(s.windowSize, 1);
        double ratioBefore = (double) s.tokensUsed / ratioDenom;
        boolean compacted = false;

        double compactThreshold = props.getLlm().getContext().getCompactThresholdRatio();
        if (ratioBefore >= compactThreshold && request.messages.size() > 6) {
            compact(request, s);
            compacted = true;
        }

        s.tokensUsed += estimated;
        double ratio = (double) s.tokensUsed / ratioDenom;
        return new ContextCheck(s.tokensUsed, s.windowSize, ratio, compacted, s.lastSummary);
    }

    /** 压缩: 保留首条 user 与最近 4 条消息, 中间以一条摘要消息代替。 */
    private void compact(LlmRequest request, State s) {
        List<Message> msgs = request.messages;
        int keepTail = Math.min(4, Math.max(2, msgs.size() / 2));
        List<Message> compacted = new ArrayList<>();
        compacted.add(msgs.get(0));
        String summary = s.lastSummary.isBlank()
                ? "(早期上下文已压缩: 包括此前的工具调用与中间结果)"
                : "(早期上下文已压缩, 摘要: " + s.lastSummary + ")";
        Message marker = Message.user(summary);
        marker.blocks.add(com.nexus.agent.llm.LlmTypes.Block.text(
                "以上为压缩摘要, 请基于当前任务继续, 不要重复已完成步骤。"));
        compacted.add(marker);
        compacted.addAll(msgs.subList(msgs.size() - keepTail, msgs.size()));
        request.messages = compacted;
        s.compactions++;
    }

    /** 任务结束时把最终输出沉淀为记忆摘要(下一任务 brief 注入)。 */
    public void remember(String runId, String agent, String summary) {
        State s = state(runId, agent);
        s.lastSummary = summary.length() > 600 ? summary.substring(0, 600) + "…" : summary;
    }

    public void clear(String runId, String agent) {
        states.remove(runId + "::" + agent);
    }

    public record ContextCheck(long tokensUsed, long windowSize, double ratio, boolean compacted, String summary) {}
}
