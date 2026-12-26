package com.nexus.agent.llm;

import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;

/**
 * 确定性仿真大脑脚本 —— 由业务场景注册, 按 Agent 名称路由。
 *
 * 定位(与生产实践对齐):
 *  - 评测/回归: 可复现的确定性行为, 用于 Agent 质量基准;
 *  - 演示/CI: 无 API Key 环境下完整演示 Runtime / 编排 / 工具链;
 *  - 降级兜底: 真实 Provider 全部不可用时的最后保障。
 * 脚本产出的工具调用与真实模型一致, 由同一套 Runtime 工具循环真实执行。
 */
public interface ScriptedBrain {

    /** 路由键(通常为 Agent 名)。 */
    String agentName();

    /** 依据当前请求上下文(消息历史/工具定义/元数据)生成确定性响应。 */
    LlmResponse respond(LlmRequest request);
}
