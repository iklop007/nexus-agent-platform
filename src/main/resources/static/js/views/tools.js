/** 工具与权限: 工具目录 / 审批模式 / RBAC / 审计日志。 */
import { api } from '../api.js';
import { esc, riskBadge, fmtTime } from '../format.js';

export async function render(view) {
  view.innerHTML = '';
  const [tools, policies] = await Promise.all([
    api.get('/api/platform/tools'),
    api.get('/api/platform/security/policies'),
  ]);

  view.innerHTML = `
  <div class="grid g-2 mb-12" style="align-items:start">
    <div class="panel">
      <div class="panel-head"><div class="panel-title">工具注册表(JSON Schema 契约)</div></div>
      <table class="table">
        <thead><tr><th>工具</th><th>说明</th><th>风险分级</th></tr></thead>
        <tbody>
          ${tools.map((t) => `
          <tr>
            <td class="mono" style="color:var(--accent)">${esc(t.name)}</td>
            <td style="max-width:330px">${esc(t.description)}</td>
            <td>${riskBadge(t.risk)}</td>
          </tr>`).join('')}
        </tbody>
      </table>
    </div>
    <div>
      <div class="panel mb-12">
        <div class="panel-head"><div class="panel-title">审批模式(运行时可选)</div></div>
        ${policies.approvalModes.map((m) => `
          <div class="task-row">
            <div class="task-name">
              <div class="task-title">${esc(m.label)}</div>
              <div class="task-agent">${esc(m.desc)}</div>
            </div>
          </div>`).join('')}
      </div>
      <div class="panel">
        <div class="panel-head"><div class="panel-title">RBAC 角色</div></div>
        ${policies.roles.map((r) => `
          <div class="task-row">
            <div class="task-ico" style="background:var(--accent-dim);color:var(--accent);width:auto;padding:2px 8px;font-family:var(--mono);font-size:10.5px">${esc(r.role)}</div>
            <div class="task-name"><div class="task-agent">${esc(r.capabilities)}</div></div>
          </div>`).join('')}
      </div>
    </div>
  </div>
  <div class="panel">
    <div class="panel-head">
      <div class="panel-title">审批审计日志</div>
      <span class="badge b-gray">${policies.auditLog.length} 条</span>
    </div>
    <table class="table">
      <thead><tr><th>运行</th><th>Agent</th><th>工具</th><th>决策</th><th>操作人</th></tr></thead>
      <tbody>
        ${policies.auditLog.slice(-20).reverse().map((r) => `
        <tr>
          <td class="mono">${esc(r.runId)}</td>
          <td>${esc(r.agent)}</td>
          <td class="mono" style="color:var(--warning)">${esc(r.tool)}</td>
          <td>${r.decision === 'APPROVE'
            ? '<span class="badge b-good">✓ 批准</span>'
            : '<span class="badge b-crit">✕ 拒绝</span>'}</td>
          <td class="mono muted">${esc(r.operator)}</td>
        </tr>`).join('') || '<tr><td colspan="5" class="empty">暂无审批记录 — 在编排台运行高危审批流程后此处留痕</td></tr>'}
      </tbody>
    </table>
  </div>`;
}
