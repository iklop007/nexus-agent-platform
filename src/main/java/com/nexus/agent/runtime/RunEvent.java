package com.nexus.agent.runtime;

import java.util.Map;

/**
 * Run 事件 —— 事件溯源的最小单元, 也是 Trace 与前端实时的唯一数据源。
 * 每条事件持久化到 runs/<id>/events.jsonl, 支持崩溃恢复重放(检查点语义)。
 * 事件类型(type)即 Span 类型: 前端按父子关系渲染瀑布图。
 */
public record RunEvent(
        long seq,
        long ts,
        String type,
        String agent,
        String task,
        String spanId,
        String parentSpanId,
        Map<String, Object> data) {

    public static RunEvent of(long seq, String type, String agent, String task,
                              String spanId, String parentSpanId, Map<String, Object> data) {
        return new RunEvent(seq, System.currentTimeMillis(), type, agent, task, spanId, parentSpanId, data);
    }
}
