package com.nexus.agent.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nexus.agent.config.NexusProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Run 存储 —— 内存主副本 + 文件持久化:
 *  - 事件追加写 runs/<id>/events.jsonl(事件溯源, 崩溃后可重放);
 *  - 元数据快照 runs/<id>/run.json(重启后恢复运行列表与状态)。
 * 生产演进路径: 事件流接入 Kafka + 快照入关系库, 接口不变。
 */
@Component
public class RunStore {

    private static final Logger log = LoggerFactory.getLogger(RunStore.class);

    private final Map<String, RunRecord> records = new ConcurrentHashMap<>();
    private final Path runsDir;
    private final ObjectMapper mapper;

    public RunStore(NexusProperties props, ObjectMapper mapper) {
        this.mapper = mapper;
        this.runsDir = Paths.get(props.getDataDir(), "runs").toAbsolutePath().normalize();
    }

    @PostConstruct
    public void load() {
        try {
            Files.createDirectories(runsDir);
            try (var stream = Files.list(runsDir)) {
                List<Path> dirs = stream.filter(Files::isDirectory).sorted().toList();
                for (Path dir : dirs) {
                    Path meta = dir.resolve("run.json");
                    if (!Files.exists(meta)) continue;
                    try {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> m = mapper.readValue(Files.readString(meta), Map.class);
                        RunRecord r = new RunRecord(
                                String.valueOf(m.get("id")),
                                String.valueOf(m.get("scenarioId")),
                                String.valueOf(m.get("scenarioName")),
                                String.valueOf(m.get("requirement")),
                                String.valueOf(m.get("approvalMode")),
                                Boolean.TRUE.equals(m.get("autoApprove")));
                        r.state = RunState.valueOf(String.valueOf(m.get("state")));
                        r.createdAt = ((Number) m.get("createdAt")).longValue();
                        r.updatedAt = ((Number) m.get("updatedAt")).longValue();
                        if (m.get("startedAt") instanceof Number n) r.startedAt = n.longValue();
                        if (m.get("finishedAt") instanceof Number n) r.finishedAt = n.longValue();
                        r.summary = String.valueOf(m.getOrDefault("summary", ""));
                        r.error = String.valueOf(m.getOrDefault("error", ""));
                        // 进程崩溃遗留的非终态运行: 标记为 FAILED(重启恢复语义)
                        if (!r.state.terminal()) {
                            r.state = RunState.FAILED;
                            r.error = "平台重启, 运行被中断(事件日志已保留)";
                            r.finishedAt = System.currentTimeMillis();
                        }
                        records.put(r.id, r);
                    } catch (Exception e) {
                        log.warn("恢复运行 {} 失败: {}", dir.getFileName(), e.getMessage());
                    }
                }
            }
            log.info("RunStore 恢复 {} 条历史运行", records.size());
        } catch (Exception e) {
            log.error("RunStore 初始化失败", e);
        }
    }

    public RunRecord create(RunRecord record) {
        records.put(record.id, record);
        persistMeta(record);
        return record;
    }

    public RunRecord get(String id) {
        return records.get(id);
    }

    public List<RunRecord> list() {
        return records.values().stream()
                .sorted((a, b) -> Long.compare(b.createdAt, a.createdAt))
                .collect(java.util.stream.Collectors.toList());
    }

    public int count() { return records.size(); }

    /** 追加事件(持久化 + 订阅广播由 EventHub 完成, 这里只写文件)。 */
    public void appendEvent(RunRecord run, RunEvent event) {
        run.events.add(event);
        run.touch();
        try {
            Path file = runDir(run.id).resolve("events.jsonl");
            String line = mapper.writeValueAsString(event) + "\n";
            Files.writeString(file, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception e) {
            log.error("事件持久化失败 run={}: {}", run.id, e.getMessage());
        }
    }

    public void persistMeta(RunRecord run) {
        try {
            Files.createDirectories(runDir(run.id));
            Path meta = runDir(run.id).resolve("run.json");
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", run.id);
            m.put("scenarioId", run.scenarioId);
            m.put("scenarioName", run.scenarioName);
            m.put("requirement", run.requirement);
            m.put("approvalMode", run.approvalMode);
            m.put("autoApprove", run.autoApprove);
            m.put("state", run.state.name());
            m.put("createdAt", run.createdAt);
            m.put("updatedAt", run.updatedAt);
            m.put("startedAt", run.startedAt);
            m.put("finishedAt", run.finishedAt);
            m.put("summary", run.summary);
            m.put("error", run.error);
            Files.writeString(meta, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(m));
        } catch (Exception e) {
            log.error("元数据持久化失败 run={}: {}", run.id, e.getMessage());
        }
    }

    public Path runDir(String runId) {
        Path dir = runsDir.resolve(com.nexus.agent.security.Sandbox.sanitizeId(runId));
        try {
            Files.createDirectories(dir);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return dir;
    }

    /** 事件回放(前端重连/详情页用)。 */
    public List<RunEvent> events(String runId, long sinceSeq) {
        RunRecord r = records.get(runId);
        if (r == null) return List.of();
        synchronized (r.events) {
            List<RunEvent> out = new ArrayList<>();
            for (RunEvent e : r.events) {
                if (e.seq() > sinceSeq) out.add(e);
            }
            return out;
        }
    }
}
