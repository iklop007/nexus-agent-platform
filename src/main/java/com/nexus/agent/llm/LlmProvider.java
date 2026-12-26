package com.nexus.agent.llm;

import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;

/**
 * LLM Provider 抽象 —— 三种实现:
 *  1. AnthropicProvider      : Claude Messages API(生产)
 *  2. OpenAiCompatProvider   : DeepSeek / Qwen / GLM / OpenAI 等 OpenAI 兼容端点(生产)
 *  3. ScriptedBrainProvider  : 本地确定性仿真大脑(评测/演示/CI; 亦是任何模型的降级兜底)
 */
public interface LlmProvider {

    /** Provider 唯一名, 如 anthropic / openai-compat / deterministic */
    String name();

    /** 是否为真实模型调用(非本地仿真) */
    boolean isReal();

    /** 是否已配置(无 API Key 的 Provider 不可用, 由网关降级路由) */
    boolean configured();

    /**
     * 完成一次单轮调用(阻塞式)。失败抛 {@link LlmTypes.LlmException},
     * 重试/降级由 {@link LlmGateway} 负责, Provider 自身保持无状态。
     */
    LlmResponse complete(LlmRequest request);
}
