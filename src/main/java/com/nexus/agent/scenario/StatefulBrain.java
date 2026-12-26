package com.nexus.agent.scenario;

import com.nexus.agent.llm.LlmTypes;
import com.nexus.agent.llm.LlmTypes.Block;
import com.nexus.agent.llm.LlmTypes.BlockType;
import com.nexus.agent.llm.LlmTypes.LlmRequest;
import com.nexus.agent.llm.LlmTypes.LlmResponse;
import com.nexus.agent.llm.LlmTypes.StopReason;

import java.util.Map;
import java.util.UUID;

/**
 * 确定性大脑脚本基类 —— 依据请求消息历史(assistant 消息数)推进剧本。
 * 脚本产出的工具调用与真实模型同构, 由 Runtime 真实执行;
 * 后续轮次可读取上一轮工具的真实结果并引用(如把 SQL 查询数字写进报告)。
 */
public abstract class StatefulBrain implements com.nexus.agent.llm.ScriptedBrain {

    /** 已产生的 assistant 轮数 = 剧本进度。 */
    protected static int turnOf(LlmRequest request) {
        int turns = 0;
        for (LlmTypes.Message m : request.messages) {
            if (m.role == LlmTypes.Role.ASSISTANT) turns++;
        }
        return turns;
    }

    /** 上一轮工具结果文本(合并)。 */
    protected static String lastToolResults(LlmRequest request) {
        StringBuilder sb = new StringBuilder();
        if (request.messages.isEmpty()) return "";
        LlmTypes.Message last = request.messages.get(request.messages.size() - 1);
        if (last.role != LlmTypes.Role.USER) return "";
        for (Block b : last.blocks) {
            if (b.type == BlockType.TOOL_RESULT) {
                sb.append(b.toolContent).append("\n");
            }
        }
        return sb.toString();
    }

    /** 全部历史工具结果文本(合并, 供跨轮引用真实数据)。 */
    protected static String allToolResults(LlmRequest request) {
        StringBuilder sb = new StringBuilder();
        for (LlmTypes.Message m : request.messages) {
            if (m.role != LlmTypes.Role.USER) continue;
            for (Block b : m.blocks) {
                if (b.type == BlockType.TOOL_RESULT) {
                    sb.append(b.toolContent).append("\n");
                }
            }
        }
        return sb.toString();
    }

    /** 文本响应。 */
    protected LlmResponse text(String text) {
        LlmResponse resp = new LlmResponse();
        resp.blocks.add(Block.text(text));
        resp.stopReason = StopReason.END_TURN;
        return resp;
    }

    /** 思考 + 单个工具调用。 */
    protected LlmResponse tool(String thought, String toolName, Map<String, Object> input) {
        LlmResponse resp = new LlmResponse();
        if (thought != null && !thought.isBlank()) {
            resp.blocks.add(Block.text(thought));
        }
        resp.blocks.add(Block.toolUse("toolu-" + UUID.randomUUID().toString().substring(0, 8),
                toolName, input));
        resp.stopReason = StopReason.TOOL_USE;
        return resp;
    }

    /** 思考 + 并行工具调用。 */
    protected LlmResponse tools(String thought, String toolName1, Map<String, Object> in1,
                                String toolName2, Map<String, Object> in2) {
        LlmResponse resp = new LlmResponse();
        if (thought != null && !thought.isBlank()) {
            resp.blocks.add(Block.text(thought));
        }
        resp.blocks.add(Block.toolUse("toolu-" + UUID.randomUUID().toString().substring(0, 8), toolName1, in1));
        resp.blocks.add(Block.toolUse("toolu-" + UUID.randomUUID().toString().substring(0, 8), toolName2, in2));
        resp.stopReason = StopReason.TOOL_USE;
        return resp;
    }
}
