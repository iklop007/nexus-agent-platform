package com.nexus.agent.scenario;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 场景注册表 —— 平台可编排的业务场景目录。 */
@Component
public class ScenarioRegistry {

    private final Map<String, ScenarioSpec> scenarios = new LinkedHashMap<>();

    public void register(ScenarioSpec spec) {
        scenarios.put(spec.id(), spec);
    }

    public ScenarioSpec get(String id) {
        return scenarios.get(id);
    }

    public List<ScenarioSpec> all() {
        return new ArrayList<>(scenarios.values());
    }

    public List<Map<String, Object>> catalog() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ScenarioSpec s : scenarios.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", s.id());
            row.put("name", s.name());
            row.put("description", s.description());
            row.put("category", s.category());
            row.put("leaderAgent", s.leaderAgentId());
            row.put("agentCount", s.agents().size());
            row.put("taskCount", s.planTemplate().tasks().size());
            out.add(row);
        }
        return out;
    }
}
