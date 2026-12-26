/** Nexus 控制台入口: 路由 / 顶栏 / 审批弹窗 / 混沌开关 / 环境徽章。 */
import { api } from './api.js';
import { toast, esc, stateBadge } from './format.js';
import * as overview from './views/overview.js';
import * as studio from './views/studio.js';
import * as topology from './views/topology.js';
import * as runs from './views/runs.js';
import * as tools from './views/tools.js';
import * as knowledge from './views/knowledge.js';
import * as evalView from './views/eval.js';
import * as architecture from './views/architecture.js';

const ROUTES = {
  overview: { title: '总览', render: overview.render },
  studio: { title: '编排台', render: studio.render },
  topology: { title: '多Agent拓扑', render: topology.render },
  runs: { title: '运行记录', render: runs.render },
  tools: { title: '工具与权限', render: tools.render },
  knowledge: { title: '知识库', render: knowledge.render },
  eval: { title: '评测中心', render: evalView.render },
  architecture: { title: '系统架构', render: architecture.render },
};

const view = document.getElementById('view');
let currentRoute = null;
let approvalPoll = null;

function parseHash() {
  const parts = location.hash.replace(/^#\/?/, '').split('/').filter(Boolean);
  return { route: parts[0] || 'overview', param: parts[1] };
}

async function navigate() {
  const { route, param } = parseHash();
  const target = ROUTES[route] || ROUTES.overview;
  document.getElementById('page-title').textContent = target.title;
  document.querySelectorAll('.nav-item').forEach((el) => {
    el.classList.toggle('active', el.dataset.route === (ROUTES[route] ? route : 'overview'));
  });
  // 清理上一视图的订阅
  [studio, topology, evalView].forEach((v) => v.destroy && v.destroy());
  currentRoute = { ...target, param };
  try {
    await target.render(view, param);
    evalView.afterRender && evalView.afterRender();
  } catch (e) {
    view.innerHTML = `<div class="empty">加载失败: ${esc(e.message)}</div>`;
  }
}

/** 环境徽章: 模型绑定是否全为确定性仿真。 */
async function refreshEnvBadge() {
  try {
    const models = await api.get('/api/platform/models');
    const anyReal = models.some((m) => m.isReal);
    const badge = document.getElementById('env-badge');
    badge.classList.toggle('real', anyReal);
    badge.innerHTML = anyReal
      ? '<span class="dot dot-ok"></span> 真实模型已接入'
      : '<span class="dot dot-ok"></span> 确定性仿真模式(无 Key 降级)';
  } catch {}
}

/** 混沌开关(admin)。 */
async function refreshChaos() {
  try {
    const chaos = await api.get('/api/platform/chaos');
    const sw = document.getElementById('chaos-switch');
    sw.checked = chaos.enabled;
    sw.disabled = api.role !== 'admin';
    sw.closest('.chaos-toggle').classList.toggle('on', chaos.enabled);
    sw.closest('.chaos-toggle').title = api.role === 'admin'
      ? '混沌工程: 模拟主模型故障, 验证降级自愈'
      : '混沌注入需要 admin 角色';
  } catch {}
}

/** 审批门轮询: 任一运行出现 WAITING_APPROVAL 时弹窗。 */
async function pollApprovals() {
  try {
    const runsList = await api.get('/api/runs');
    const waiting = runsList.find((r) => r.state === 'WAITING_APPROVAL');
    const modal = document.getElementById('approval-modal');
    if (waiting) {
      if (modal.hidden) {
        document.getElementById('approval-sub').textContent =
          `运行 ${waiting.id} · ${esc(waiting.scenarioName)}`;
        document.getElementById('approval-rows').innerHTML = `
          <div class="approval-row">
            <div class="ar-tool">${esc(waiting.pendingApprovalTool)}</div>
            <div class="ar-desc">${esc(waiting.pendingApprovalDesc)}</div>
            <div class="small muted" style="margin-top:4px">发起: ${esc(waiting.pendingApprovalAgent)} · 任务: ${esc(waiting.pendingApprovalTask)}</div>
          </div>`;
        modal.hidden = false;
        modal.dataset.runId = waiting.id;
      }
    }
  } catch {}
}

async function decide(approve) {
  const modal = document.getElementById('approval-modal');
  const runId = modal.dataset.runId;
  try {
    await api.post(`/api/runs/${runId}/approve`, { approve });
    modal.hidden = true;
    toast(approve ? '已批准执行' : '已拒绝该操作', approve ? 'ok' : 'err');
  } catch (e) {
    toast('审批操作失败: ' + e.message, 'err');
  }
}

/** 顶栏与全局事件绑定。 */
function wireShell() {
  document.getElementById('role-select').addEventListener('change', (e) => {
    api.setRole(e.target.value);
    refreshChaos();
    toast(`角色已切换为 ${e.target.value}(所有请求携带 X-Nexus-Role)`, '');
    navigate();
  });
  document.getElementById('chaos-switch').addEventListener('change', async (e) => {
    try {
      await api.post('/api/platform/chaos', { enabled: e.target.checked, failRate: 1.0, maxFailures: 60 });
      toast(e.target.checked ? '混沌注入已开启: 主模型 100% 故障, 观察降级自愈' : '混沌注入已关闭', e.target.checked ? 'warn' : 'ok');
      refreshChaos();
    } catch (err) {
      toast('需要 admin 角色: ' + err.message, 'err');
      e.target.checked = false;
      refreshChaos();
    }
  });
  document.getElementById('approval-accept').addEventListener('click', () => decide(true));
  document.getElementById('approval-reject').addEventListener('click', () => decide(false));
  window.addEventListener('hashchange', navigate);
}

// 启动
wireShell();
document.getElementById('role-select').value = api.role;
refreshEnvBadge();
refreshChaos();
approvalPoll = setInterval(pollApprovals, 1500);
navigate();
