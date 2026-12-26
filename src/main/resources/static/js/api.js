/** API 客户端 —— 角色头注入(RBAC 演示) + 统一错误处理。 */
export const api = {
  role: localStorage.getItem('nexus-role') || 'operator',

  setRole(role) {
    this.role = role;
    localStorage.setItem('nexus-role', role);
  },

  async request(method, path, body) {
    const res = await fetch(path, {
      method,
      headers: {
        'Content-Type': 'application/json',
        'X-Nexus-Role': this.role,
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    if (!res.ok) {
      let msg = res.statusText;
      try { const j = await res.json(); msg = j.error || j.message || msg; } catch {}
      const err = new Error(msg);
      err.status = res.status;
      throw err;
    }
    return res.json();
  },

  get: (path) => api.request('GET', path),
  post: (path, body) => api.request('POST', path, body || {}),
};

/** 事件流订阅: 先补拉历史(since=lastSeq)再接 SSE 实时流。 */
export function subscribeRun(runId, lastSeq, onEvent) {
  let closed = false;
  const handlers = [];
  const cleanup = () => {
    closed = true;
    handlers.forEach((h) => h());
  };

  (async () => {
    try {
      const history = await api.get(`/api/runs/${runId}/events?since=${lastSeq}`);
      if (closed) return;
      history.forEach(onEvent);
    } catch (e) { /* 历史拉取失败不阻塞实时流 */ }

    const es = new EventSource(`/api/runs/${runId}/events/stream`);
    handlers.push(() => es.close());
    es.addEventListener('event', (e) => {
      try { onEvent(JSON.parse(e.data)); } catch {}
    });
    es.onerror = () => es.close();
  })();

  return cleanup;
}

/** 轮询运行详情直至终态或变化。 */
export function watchRun(runId, intervalMs, onUpdate, onTerminal) {
  let stopped = false;
  const tick = async () => {
    if (stopped) return;
    try {
      const detail = await api.get(`/api/runs/${runId}`);
      const terminal = ['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(detail.state);
      onUpdate(detail);
      if (terminal) { onTerminal && onTerminal(detail); return; }
      setTimeout(tick, intervalMs);
    } catch (e) {
      setTimeout(tick, intervalMs * 2);
    }
  };
  tick();
  return () => { stopped = true; };
}
