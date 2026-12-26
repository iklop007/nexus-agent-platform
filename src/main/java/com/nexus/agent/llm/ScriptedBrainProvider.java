package com.nexus.agent.llm;

import com.nexus.agent.llm.LlmTypes.Block;
import com.nexus.agent.llm.LlmTypes.BlockType;
import com.nexus.agent.llm.LlmTypes.LlmException;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;
import com.nexus.agent.llm.LlmTypes.StopReason;
import org.springframework.stereotype.Component;

/**
 * 本地确定性仿真大脑 Provider —— 永远可用(configured() 恒为 true)。
 * 既是零依赖演示模式, 也是任何模型别名在真实 Provider 不可用时的降级兜底绑定目标。
 */
@Component
public class ScriptedBrainProvider implements LlmProvider {

    private final BrainRouter router;

    public ScriptedBrainProvider(BrainRouter router) {
        this.router = router;
    }

    @Override public String name() { return "deterministic"; }
    @Override public boolean isReal() { return false; }
    @Override public boolean configured() { return true; }

    @Override
    public LlmResponse complete(LlmRequest request) {
        String agent = request.metadata.get("agent");
        ScriptedBrain brain = agent == null ? null : router.find(agent);
        if (brain == null) {
            throw new LlmException(LlmException.Kind.BAD_REQUEST,
                    "未注册 Agent '" + agent + "' 的确定性仿真大脑脚本");
        }
        LlmResponse resp = brain.respond(request);
        // 仿真模式按启发式估算 token 用量(真实模式以 API usage 为准)
        long in = TokenEstimator.estimateRequest(request);
        long out = 0;
        for (Block b : resp.blocks) {
            if (b.type == BlockType.TEXT) out += TokenEstimator.estimateText(b.text);
            else if (b.type == BlockType.TOOL_USE) out += 40 + TokenEstimator.estimateText(String.valueOf(b.toolInput));
        }
        resp.usage = new LlmTypes.Usage(in, out);
        resp.provider = name();
        if (resp.stopReason == null) resp.stopReason = StopReason.END_TURN;
        return resp;
    }
}
