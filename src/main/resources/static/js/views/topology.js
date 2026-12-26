/** 多Agent拓扑 —— 协作图实时渲染(任务依赖 DAG + 并行波次)。 */
import { api, watchRun } from '../api.js';
import { esc, stateBadge, fmtDuration } from '../format.js';

let cleanupFns = [];

export function destroy() {
  cleanupFns.forEach((f) => { try { f(); } catch {} });
  cleanupFns = [];
}

export async function render(view) {
  destroy();
  view.innerHTML = '';
  const [runs, agents] = await Promise.all([
    api.get('/api/runs'),
    api.get('/api/platform/agents'),
  ]);
  const agentMap = {};
  agents.forEach((a) => { agentMap[a.id] = a; });

  const active = runs.find((r) => ['RUNNING', 'WAITING_APPROVAL'].includes(r.state))
    || runs.find((r) => !['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(r.state));

  view.innerHTML = `
  <div class="grid g-3 mb-12">
    ${runs.slice(0, 3).map((r) => `
      <div class="panel" style="cursor:pointer" onclick="location.hash='#/topology/${r.id}'">
        <div class="flex space-between mb-8">
          <span class="mono small muted">${esc(r.id)}</span>
          ${stateBadge(r.state)}
        </div>
        <div style="font-weight:600">${esc(r.scenarioName)}</div>
        <div class="small muted mt-8">${esc(String(r.requirement).slice(0, 60))}${r.requirement.length > 60 ? '…' : ''}</div>
      </div>`).join('') || '<div class="panel">暂无运行</div>'}
  </div>
  <div class="panel" id="topo-panel">
    <div class="panel-head">
      <div class="panel-title" id="topo-title">协作图 — ${active ? esc(active.id) : '选择一个运行'}</div>
      ${active ? `<span id="topo-state">${stateBadge(active.state)}</span>` : ''}
    </div>
    <div id="topo-box"><div class="empty">暂无运行数据</div></div>
  </div>`;

  if (active) renderGraph(active.id, agentMap, cleanupFns);
}

function renderGraph(runId, agentMap, cleanupFns) {
  const box = document.getElementById('topo-box');
  const draw = (detail) => {
    const tasks = detail.tasks || [];
    if (!tasks.length) { box.innerHTML = '<div class="empty">规划中…</div>'; return; }
    const W = 920, H = Math.max(360, tasks.length * 34 + 90);
    // 迭代计算层级(最长依赖链)
    const levelCache = new Map();
    let changed = true;
    let guard = 0;
    while (changed && guard++ < tasks.length + 2) {
      changed = false;
      for (const t of tasks) {
        const l = t.dependsOn.length === 0 ? 0
          : 1 + Math.max(...t.dependsOn.map((d) => levelCache.get(d) ?? 0));
        if (levelCache.get(t.id) !== l) { levelCache.set(t.id, l); changed = true; }
      }
    }
    const levels = new Map();
    tasks.forEach((t) => {
      const l = levelCache.get(t.id);
      if (!levels.has(l)) levels.set(l, []);
      levels.get(l).push(t);
    });
    const maxLevel = Math.max(...levelCache.values());

    const lw = W / (maxLevel + 1);
    const nodes = tasks.map((t) => {
      const l = levelCache.get(t.id);
      const idx = levels.get(l).indexOf(t);
      return {
        t,
        x: lw * 0.5 + l * lw,
        y: 40 + idx * 64 + (H - 40 - levels.get(l).length * 64) / 2,
      };
    });

    let svg = `<svg class="topo-svg" viewBox="0 0 ${W} ${H}" style="max-width:100%">`;
    svg += `<defs><marker id="arrow" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto"><path d="M0,0 L10,5 L0,10 z" fill="#383835"/></marker></defs>`;
    // 边(依赖)
    tasks.forEach((t) => {
      const from = nodes.find((n) => n.t.id === t.id);
      t.dependsOn.forEach((dep) => {
        const to = nodes.find((n) => n.t.id === dep);
        if (!from || !to) return;
        const active = t.status === 'RUNNING' && to.t.status === 'SUCCEEDED';
        svg += `<path class="topo-edge ${active ? 'active' : ''}" d="M ${to.x + 92} ${to.y} C ${(to.x + from.x) / 2} ${to.y}, ${(to.x + from.x) / 2} ${from.y}, ${from.x - 92} ${from.y}" marker-end="url(#arrow)"/>`;
      });
    });
    // 节点
    nodes.forEach(({ t, x, y }) => {
      const agent = agentMap[t.agent] || { name: t.agent, roleTitle: '' };
      const cls = t.status.toLowerCase();
      svg += `<g class="topo-node ${cls}" transform="translate(${x - 92} ${y - 18})" onclick="location.hash='#/runs/${runId}'">
        <rect width="184" height="36"/>
        <text x="12" y="14" font-size="10.5" fill="#c3c2b7">${esc(t.title)}</text>
        <text x="12" y="28" font-size="9.5" fill="#898781">${esc(agent.name)} · ${t.status === 'RUNNING' ? '执行中' : t.status === 'SUCCEEDED' ? '完成' : t.status === 'FAILED' ? '失败' : '待执行'}${t.approvalGate ? ' · 🛡审批' : ''}</text>
      </g>`;
      // 状态点
      const dotColor = t.status === 'SUCCEEDED' ? '#0ca30c' : t.status === 'RUNNING' ? '#3987e5'
        : t.status === 'FAILED' ? '#d03b3b' : '#898781';
      const dotClass = t.status === 'RUNNING' ? 'dot-run' : '';
      svg += `<circle cx="${x - 84}" cy="${y}" r="4.5" fill="${dotColor}">
        ${dotClass ? `<animate attributeName="opacity" values="1;0.3;1" dur="1.2s" repeatCount="indefinite"/>` : ''}
      </circle>`;
    });
    svg += '</svg>';
    box.innerHTML = svg;
  };

  api.get(`/api/runs/${runId}`).then(draw);
  const un = watchRun(runId, 1500, draw);
  cleanupFns.push(un);
}
