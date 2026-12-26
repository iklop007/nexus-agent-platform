package com.nexus.agent.harness;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Agent 注册表 —— 平台全部 Agent 定义。场景模块在启动时注册。 */
@Component
public class AgentRegistry {

    private final Map<String, AgentSpec> agents = new LinkedHashMap<>();

    public void register(AgentSpec spec) {
        agents.put(spec.id(), spec);
    }

    public AgentSpec get(String id) {
        return agents.get(id);
    }

    public List<AgentSpec> all() {
        return new ArrayList<>(agents.values());
    }

    public List<Map<String, Object>> catalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AgentSpec a : agents.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", a.id());
            row.put("name", a.name());
            row.put("roleTitle", a.roleTitle());
            row.put("model", a.model());
            row.put("tools", a.toolNames());
            row.put("description", a.description());
            out.add(row);
        }
        return out;
    }
}
