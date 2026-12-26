package com.nexus.agent.scenario;

import com.nexus.agent.harness.AgentSpec;
import com.nexus.agent.planner.Plan;

import java.util.List;

/** 场景规范 —— 一个业务场景 = Agent 集 + 规划模板 + 入口提示词。 */
public record ScenarioSpec(
        String id,
        String name,
        String description,
        String category,
        List<AgentSpec> agents,
        String leaderAgentId,
        Plan planTemplate,
        String entryPromptTemplate) {

    /** 将用户需求注入入口提示词。 */
    public String buildEntryPrompt(String requirement) {
        return entryPromptTemplate.replace("{{requirement}}", requirement);
    }
}
