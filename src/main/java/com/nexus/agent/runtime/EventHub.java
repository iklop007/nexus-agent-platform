package com.nexus.agent.runtime;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 事件总线 —— Run 事件的发布/订阅中枢(SSE 实时推送的数据源)。
 * 事件先落 RunStore(持久化)再广播(订阅者), 保证"先落盘后可见"。
 */
@Component
public class EventHub {

    private final RunStore store;
    private final Map<String, CopyOnWriteArrayList<Consumer<RunEvent>>> subscribers = new ConcurrentHashMap<>();

    public EventHub(RunStore store) {
        this.store = store;
    }

    /** 发布事件: 落盘 → 广播。返回事件(含 seq)。 */
    public RunEvent publish(RunRecord run, String type, String agent, String task,
                            String spanId, String parentSpanId, Map<String, Object> data) {
        RunEvent event = RunEvent.of(run.nextSeq(), type, agent, task, spanId, parentSpanId, data);
        store.appendEvent(run, event);
        CopyOnWriteArrayList<Consumer<RunEvent>> list = subscribers.get(run.id);
        if (list != null) {
            for (Consumer<RunEvent> c : list) {
                try { c.accept(event); } catch (Exception ignored) { }
            }
        }
        return event;
    }

    /** 直接发布已有事件对象。 */
    public void publishRaw(RunRecord run, RunEvent event) {
        store.appendEvent(run, event);
        CopyOnWriteArrayList<Consumer<RunEvent>> list = subscribers.get(run.id);
        if (list != null) {
            for (Consumer<RunEvent> c : list) {
                try { c.accept(event); } catch (Exception ignored) { }
            }
        }
    }

    public void subscribe(String runId, Consumer<RunEvent> consumer) {
        subscribers.computeIfAbsent(runId, k -> new CopyOnWriteArrayList<>()).add(consumer);
    }

    public void unsubscribe(String runId, Consumer<RunEvent> consumer) {
        CopyOnWriteArrayList<Consumer<RunEvent>> list = subscribers.get(runId);
        if (list != null) list.remove(consumer);
    }

    public int subscriberCount(String runId) {
        CopyOnWriteArrayList<Consumer<RunEvent>> list = subscribers.get(runId);
        return list == null ? 0 : list.size();
    }

    public List<String> activeStreams() {
        return subscribers.entrySet().stream()
                .filter(e -> !e.getValue().isEmpty())
                .map(Map.Entry::getKey)
                .toList();
    }
}
