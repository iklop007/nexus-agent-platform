package com.nexus.agent.harness;

import java.util.List;

/**
 * Agent 定义(Harness 的核心对象):
 *  - 身份与职责: id/name/roleTitle/description
 *  - 能力集: 工具名列表(最小权限原则 —— 只授予职责所需工具)
 *  - 模型绑定: 按任务复杂度分级绑定模型(PRIMARY 主模型 / LIGHT 轻量模型)
 *  - 行为约束: systemPrompt
 */
public record AgentSpec(
        String id,
        String name,
        String roleTitle,
        String systemPrompt,
        String model,
        List<String> toolNames,
        String description) {

    public static Builder builder(String id, String name) {
        return new Builder(id, name);
    }

    public static final class Builder {
        private final String id;
        private final String name;
        private String roleTitle = "";
        private String systemPrompt = "";
        private String model = "claude-sonnet-5";
        private List<String> toolNames = List.of();
        private String description = "";

        Builder(String id, String name) { this.id = id; this.name = name; }

        public Builder roleTitle(String v) { this.roleTitle = v; return this; }
        public Builder systemPrompt(String v) { this.systemPrompt = v; return this; }
        public Builder model(String v) { this.model = v; return this; }
        public Builder tools(String... v) { this.toolNames = List.of(v); return this; }
        public Builder description(String v) { this.description = v; return this; }

        public AgentSpec build() { return new AgentSpec(id, name, roleTitle, systemPrompt, model, toolNames, description); }
    }
}
