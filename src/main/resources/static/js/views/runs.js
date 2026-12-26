/** 运行记录: 列表 + 详情(事件瀑布/工件浏览)。 */
import { api } from '../api.js';
import { esc, fmtTime, fmtDuration, stateBadge, stateDot, fmtNum } from '../format.js';
import { COLORS } from '../charts.js';

export async function render(view, runId) {
  view.innerHTML = '';
  if (!runId) {
    const runs = await api.get('/api/runs');
    view.innerHTML = `
    <div class="panel">
      <div class="panel-head"><div class="panel-title">全部运行(事件溯源持久化)</div></div>
      <table class="table">
        <thead><tr><th>运行 ID</th><th>场景</th><th>需求</th><th>状态</th><th>耗时</th><th>工具/Token</th><th>降级</th><th>创建</th></tr></thead>
        <tbody>
          ${runs.map((r) => `
          <tr style="cursor:pointer" onclick="location.hash='#/runs/${r.id}'">
            <td class="mono">${esc(r.id)}</td>
            <td>${esc(r.scenarioName)}</td>
            <td style="max-width:280px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap" title="${esc(r.requirement)}">${esc(String(r.requirement).slice(0, 46))}</td>
            <td>${stateBadge(r.state)}</td>
            <td class="num">${fmtDuration(r.durationMs)}</td>
            <td class="num">${(r.agents || []).reduce((s, a) => s + a.toolCalls, 0)} / ${fmtNum((r.agents || []).reduce((s, a) => s + a.tokens, 0))}</td>
            <td class="num">${r.degradedEvents > 0 ? `<span class="badge b-ser">${r.degradedEvents}</span>` : '<span class="muted">—</span>'}</td>
            <td class="num">${fmtTime(r.createdAt)}</td>
          </tr>`).join('') || '<tr><td colspan="8" class="empty">暂无运行记录</td></tr>'}
        </tbody>
      </table>
    </div>`;
    return;
  }

  const detail = await api.get(`/api/runs/${runId}`);
  const events = await api.get(`/api/runs/${runId}/events`);
  view.innerHTML = `
  <div class="panel mb-12">
    <div class="panel-head">
      <div class="panel-title">${esc(detail.scenarioName)} — <span class="mono">${esc(runId)}</span></div>
      <div class="flex gap-8 flex-center">
        ${stateBadge(detail.state)}
        <a class="link small" href="#/topology/${runId}">协作图 →</a>
      </div>
    </div>
    <div class="grid g-4 mb-12" style="margin-top:4px">
      <div class="kpi" style="padding:10px 12px"><div class="kpi-label">耗时</div><div class="kpi-value" style="font-size:16px;margin-top:3px">${fmtDuration(detail.durationMs)}</div></div>
      <div class="kpi" style="padding:10px 12px"><div class="kpi-label">网关尝试</div><div class="kpi-value" style="font-size:16px;margin-top:3px">${detail.gatewayAttempts}</div></div>
      <div class="kpi" style="padding:10px 12px"><div class="kpi-label">降级事件</div><div class="kpi-value" style="font-size:16px;margin-top:3px;color:${detail.degradedEvents ? 'var(--serious)' : 'inherit'}">${detail.degradedEvents}</div></div>
      <div class="kpi" style="padding:10px 12px"><div class="kpi-label">交付物</div><div class="kpi-value" style="font-size:16px;margin-top:3px">${(detail.artifacts || []).length}</div></div>
    </div>
    <div class="small muted mb-12">${esc(detail.requirement)}</div>
    ${detail.summary ? `<div class="msg-text" style="border-radius:8px;margin-bottom:12px">${esc(detail.summary)}</div>` : ''}
    ${detail.error ? `<div class="badge b-crit mb-12" style="margin-bottom:12px">✕ ${esc(detail.error)}</div>` : ''}
  </div>

  <div class="grid g-2" style="align-items:start">
    <div class="panel">
      <div class="panel-head"><div class="panel-title">Trace 瀑布(${events.length} 事件)</div></div>
      <div id="trace-box"></div>
    </div>
    <div class="panel">
      <div class="panel-head"><div class="panel-title">交付物(沙箱工件)</div></div>
      <div id="artifact-list"></div>
    </div>
  </div>`;

  // Trace 瀑布: 任务 span 与工具 span
  const traceBox = document.getElementById('trace-box');
  const t0 = events[0]?.ts || detail.createdAt;
  const tEnd = Math.max(...events.map((e) => e.ts), t0 + 1);
  const total = Math.max(tEnd - t0, 1);
  let html = '<div class="trace-row"><div style="width:150px;flex:none" class="small muted">任务 / 工具</div><div class="grow" style="position:relative;height:20px">';
  html += '</div><div style="width:56px;flex:none;text-align:right" class="small muted">耗时</div></div>';
  for (const task of detail.tasks || []) {
    if (!task.startedAt || !task.finishedAt) continue;
    const left = ((task.startedAt - t0) / total) * 100;
    const width = Math.max(((task.finishedAt - task.startedAt) / total) * 100, 0.6);
    html += `<div class="trace-row">
      <div style="width:150px;flex:none" class="small">${stateDot(task.status)} ${esc(task.title)}</div>
      <div class="grow" style="position:relative;height:20px">
        <div class="trace-bar" style="left:${left}%;width:${width}%" title="${esc(task.title)} ${fmtDuration(task.finishedAt - task.startedAt)}"></div>
      </div>
      <div style="width:56px;flex:none;text-align:right" class="small muted">${fmtDuration(task.finishedAt - task.startedAt)}</div>
    </div>`;
    // 任务内工具 span
    for (const e of events) {
      if (e.type !== 'tool.result' || e.task !== task.id) continue;
      const d = e.data || {};
      const left = ((e.ts - t0) / total) * 100;
      const width = Math.max((d.latencyMs / total) * 100, 0.5);
      html += `<div class="trace-row" style="padding-left:24px">
        <div style="width:126px;flex:none" class="small muted mono">🔧 ${esc(d.tool)}</div>
        <div class="grow" style="position:relative;height:20px">
          <div class="trace-bar tool" style="left:${left}%;width:${width}%"></div>
        </div>
        <div style="width:56px;flex:none;text-align:right" class="small muted">${d.latencyMs}ms</div>
      </div>`;
    }
  }
  traceBox.innerHTML = html || '<div class="empty">无 Trace 数据</div>';

  // 交付物
  const artList = document.getElementById('artifact-list');
  const showArtifact = (path) => {
    api.get(`/api/runs/${runId}/artifacts/${path}`).then((content) => {
      artList.innerHTML = `<div class="flex space-between mb-8">
          <span class="mono small muted">${esc(path)}</span>
          <a class="link small" id="back-arts">← 返回列表</a></div>
        <pre class="code-block">${esc(content)}</pre>`;
      document.getElementById('back-arts').addEventListener('click', renderArtifacts);
    }).catch(() => {});
  };
  const renderArtifacts = () => {
    artList.innerHTML = (detail.artifacts || []).map((p) => `
      <div class="task-row" style="cursor:pointer" data-path="${esc(p)}">
        <div class="task-ico" style="background:var(--accent-dim);color:var(--accent)">📄</div>
        <div class="task-name"><div class="task-title mono" style="font-size:12px">${esc(p)}</div></div>
      </div>`).join('') || '<div class="empty">无交付物</div>';
    artList.querySelectorAll('[data-path]').forEach((row) => {
      row.addEventListener('click', () => showArtifact(row.dataset.path));
    });
  };
  renderArtifacts();
}
