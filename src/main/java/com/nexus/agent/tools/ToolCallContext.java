package com.nexus.agent.tools;

import com.nexus.agent.knowledge.KnowledgeStore;

import java.nio.file.Path;

/** 一次工具调用的执行上下文。 */
public record ToolCallContext(
        String runId,
        String taskId,
        String agentName,
        Path sandboxDir,
        KnowledgeStore knowledge,
        SqlEngine sql) {
}
