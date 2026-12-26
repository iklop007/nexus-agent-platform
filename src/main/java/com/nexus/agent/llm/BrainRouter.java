package com.nexus.agent.llm;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 仿真大脑注册中心: Agent 名 → 脚本。场景模块启动时注册。 */
@Component
public class BrainRouter {

    private final Map<String, ScriptedBrain> brains = new ConcurrentHashMap<>();

    public void register(ScriptedBrain brain) {
        brains.put(brain.agentName(), brain);
    }

    public ScriptedBrain find(String agentName) {
        return brains.get(agentName);
    }

    public List<String> agentNames() {
        return new ArrayList<>(brains.keySet());
    }
}
