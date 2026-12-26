/**
 * 编排台 —— 创建运行 + 实时执行控制台:
 * 左侧: 场景选择 + 需求 + 审批模式; 运行中: 事件流(消息/工具/系统事件)
 * 右侧: 任务状态面板 + 上下文用量 + Agent 活动 + 审批操作
 */
import { api, subscribeRun, watchRun } from '../api.js';
import { esc, fmtTime, fmtNum, stateBadge, stateDot, modelBadge } from '../format.js';
import { COLORS } from '../charts.js';

let cleanupFns = [];

export function destroy() {
  cleanupFns.forEach((f) => { try { f(); } catch {} });
  cleanupFns = [];
}

const TASK_COLORS = ['#3987e5', '#d95926', '#199e70', '#c98500', '#d55181', '#9085e9', '#86b6ef', '#e66767'];
const taskColor = (id, idx) => TASK_COLORS[idx % TASK_COLORS.length];

export async function render(view) {
  destroy();
  view.innerHTML = '';
  const [scenarios, agents] = await Promise.all([
    api.get('/api/platform/scenarios'),
    api.get('/api/platform/agents'),
  ]);

  const agentMap = {};
  agents.forEach((a) => { agentMap[a.id] = a; });

  view.innerHTML = `
  <div class="grid g-1-2" style="align-items:start">
    <div class="panel">
      <div class="panel-head"><div class="panel-title">创建运行</div></div>
      <div id="scenario-list" class="mb-12"></div>
      <div class="field mb-12">
        <label class="field-label">业务需求(将交给 Leader Agent 规划)</label>
        <textarea class="textarea" id="req-input" placeholder="例如: 为消费信贷产品「闪贷」构建反欺诈实时规则引擎, 覆盖大额交易、凌晨大额、高危设备与境外大额四类风险, 全部质量门禁通过后发布上线。"></textarea>
      </div>
      <div class="grid g-2 mb-12">
        <div class="field">
          <label class="field-label">审批模式</label>
          <select class="select" id="approval-mode">
            <option value="dangerous" selected>高危审批(默认) — 仅高危工具需人工审批</option>
            <option value="auto">全自动 — 所有工具直接执行</option>
            <option value="strict">严格审批 — 高危+写入均需审批</option>
          </select>
        </div>
        <div class="field">
          <label class="field-label">模型路由</label>
          <select class="select" disabled>
            <option>claude-opus-5 → claude-sonnet-5 → deterministic</option>
          </select>
        </div>
      </div>
      <button class="btn btn-primary" id="start-run" style="width:100%;padding:11px">🚀 启动运行</button>
      <div class="small muted mt-8">运行将通过事件流实时展示; 高危操作(规则发布)会在此弹出审批。</div>
    </div>

    <div class="panel" id="console-panel">
      <div class="panel-head">
        <div class="panel-title" id="console-title">执行控制台</div>
        <div id="console-state" class="muted">等待创建运行…</div>
      </div>
      <div id="console-empty" class="empty">
        <div style="font-size:26px;margin-bottom:8px">⚡</div>
        创建一次运行, 实时观看多Agent协作:<br>
        规划 → 需求分析 → 规则设计 → 编码(真实编译) → 审查/审计/测试(并行)<br>
        → 策略评估(SQL) → <b>人工审批</b> → 发布
      </div>
      <div id="console-body" class="console-body" hidden>
        <div class="grid g-3">
          <div class="kpi" style="padding:10px 12px">
            <div class="kpi-label">运行状态</div>
            <div id="run-state" class="kpi-value" style="font-size:17px;margin-top:4px">—</div>
          </div>
          <div class="kpi" style="padding:10px 12px">
            <div class="kpi-label">Token 消耗</div>
            <div id="run-tokens" class="kpi-value" style="font-size:17px;margin-top:4px">—</div>
          </div>
          <div class="kpi" style="padding:10px 12px">
            <div class="kpi-label">模型 / 降级</div>
            <div id="run-model" class="kpi-value" style="font-size:14px;margin-top:4px">—</div>
          </div>
        </div>
        <div class="grid g-3">
          <div class="panel" style="padding:12px">
            <div class="panel-title mb-8">任务进度</div>
            <div id="task-list"></div>
          </div>
          <div class="panel" style="padding:12px">
            <div class="panel-title mb-8">上下文用量</div>
            <div id="ctx-list"></div>
          </div>
          <div class="panel" style="padding:12px">
            <div class="panel-title mb-8">Agent 活动</div>
            <div id="agent-list"></div>
          </div>
        </div>
        <div class="panel" style="padding:12px;flex:1;min-height:280px;max-height:46vh;overflow-y:auto" id="event-stream">
          <div class="panel-title mb-8">事件流</div>
          <div id="event-list" class="console"></div>
        </div>
      </div>
    </div>
  </div>`;

  // 场景卡片
  const list = document.getElementById('scenario-list');
  list.innerHTML = scenarios.map((s) => `
    <div class="scenario-card selected mb-8" data-scenario="${esc(s.id)}" style="margin-bottom:8px">
      <div class="sc-head">
        <div class="sc-ico">🛡️</div>
        <div>
          <div class="sc-name">${esc(s.name)}</div>
          <div class="sc-cat">${esc(s.category)} · ${s.agentCount} 个Agent · ${s.taskCount} 个任务</div>
        </div>
      </div>
      <div class="sc-desc">${esc(s.description)}</div>
      <div class="sc-meta">
        <span class="badge b-blue">Leader-Worker 编排</span>
        <span class="badge b-warn">人工审批门</span>
        <span class="badge b-aqua">真实编译测试</span>
      </div>
    </div>`).join('');

  let selected = scenarios[0]?.id;
  document.querySelectorAll('.scenario-card').forEach((card) => {
    card.addEventListener('click', () => {
      document.querySelectorAll('.scenario-card').forEach((c) => c.classList.remove('selected'));
      card.classList.add('selected');
      selected = card.dataset.scenario;
    });
  });

  // 提交
  document.getElementById('start-run').addEventListener('click', async () => {
    const requirement = document.getElementById('req-input').value.trim();
    if (!requirement) {
      document.getElementById('req-input').focus();
      return;
    }
    const btn = document.getElementById('start-run');
    btn.disabled = true; btn.textContent = '启动中…';
    try {
      const res = await api.post('/api/runs', {
        scenarioId: selected,
        requirement,
        approvalMode: document.getElementById('approval-mode').value,
        autoApprove: false,
      });
      btn.textContent = '🚀 启动运行';
      btn.disabled = false;
      startConsole(res.runId, agentMap);
    } catch (e) {
      btn.textContent = '🚀 启动运行';
      btn.disabled = false;
      alert('创建失败: ' + e.message + '(当前角色: ' + api.role + ', 需要 operator)');
    }
  });
}

function startConsole(runId, agentMap) {
  destroy();
  document.getElementById('console-empty').hidden = true;
  document.getElementById('console-body').hidden = false;
  const eventList = document.getElementById('event-list');
  const streamBox = document.getElementById('event-stream');
  eventList.innerHTML = '';

  const taskStates = new Map();
  const agentStats = new Map();
  const ctxStates = new Map();
  let lastSeq = 0;

  // 实时事件订阅(先补拉再 SSE)
  const unsub = subscribeRun(runId, 0, (e) => {
    if (e.seq <= lastSeq) return;
    lastSeq = e.seq;
    handleEvent(e);
  });
  cleanupFns.push(unsub);

  // 详情轮询(任务/指标汇总)
  const unwatch = watchRun(runId, 1500, (detail) => {
    renderTasks(detail);
    renderStats(detail);
    document.getElementById('run-state').innerHTML = stateBadge(detail.state);
    const modelEl = document.getElementById('run-model');
    modelEl.innerHTML = `${modelBadge(detail.lastModel)}${detail.degradedEvents > 0
      ? `<div class="small" style="margin-top:2px"><span class="badge b-ser">降级 ${detail.degradedEvents} 次</span></div>` : ''}`;
    document.getElementById('console-state').textContent =
      detail.state === 'RUNNING' ? '执行中…' :
      detail.state === 'WAITING_APPROVAL' ? '⚠ 等待人工审批' : '';
  });
  cleanupFns.push(unwatch);

  function handleEvent(e) {
    const d = e.data || {};
    const el = document.createElement('div');

    switch (e.type) {
      case 'plan.generated': {
        el.className = 'sys-event';
        el.innerHTML = `📋 规划生成: ${esc(d.title)}`;
        break;
      }
      case 'task.started': {
        el.className = 'sys-event';
        el.innerHTML = `▶ 任务启动: ${esc(d.title)}(第 ${d.attempt || 1} 次)`;
        break;
      }
      case 'task.completed': {
        el.className = 'sys-event';
        el.innerHTML = `✔ 任务完成: ${esc(d.title)} · 工具 ${d.toolCalls} 次 · ${fmtNum(d.tokens)} tokens`;
        break;
      }
      case 'task.failed': {
        el.className = 'sys-event';
        el.innerHTML = `✘ 任务失败: ${esc(d.title)} — ${esc(d.reason || '')}`;
        el.style.color = 'var(--critical)';
        break;
      }
      case 'task.retry': {
        el.className = 'sys-event';
        el.innerHTML = `🔁 恢复策略: 重试任务「${esc(d.title)}」`;
        el.style.color = 'var(--warning)';
        break;
      }
      case 'recovery.replan': {
        el.className = 'sys-event';
        el.innerHTML = `🧠 恢复策略: Leader 重规划(失败任务「${esc(d.failedTask)}」)`;
        el.style.color = 'var(--warning)';
        break;
      }
      case 'recovery.replanned': {
        el.className = 'sys-event';
        el.innerHTML = `🧠 重规划完成: ${esc(String(d.decision || '').slice(0, 120))}`;
        el.style.color = 'var(--warning)';
        break;
      }
      case 'agent.message': {
        el.className = 'msg';
        const name = agentMap[e.agent]?.name || e.agent;
        el.innerHTML = `
          <div class="msg-avatar">${esc(name.slice(0, 1))}</div>
          <div class="msg-body">
            <div class="msg-head">
              <span class="msg-name">${esc(name)}</span>
              <span class="msg-time">${fmtTime(e.ts)}</span>
            </div>
            <div class="msg-text">${esc(d.text)}</div>
            <div class="msg-meta">
              <span class="chip">${esc(e.agent)}</span>
              ${d.model ? `<span class="chip">${esc(d.model)}</span>` : ''}
            </div>
          </div>`;
        break;
      }
      case 'agent.turn': {
        if (d.degraded) {
          el.className = 'sys-event';
          el.innerHTML = `⚠ 模型调用降级: 尝试 ${d.attempts} 次后路由至 ${esc(d.model)}`;
          el.style.color = 'var(--serious)';
        } else {
          return; // 常规轮次不渲染, 由消息/工具卡呈现
        }
        break;
      }
      case 'tool.call': {
        el.className = 'tool-card';
        el.innerHTML = `<div class="tc-head">🔧 ${esc(d.tool)} <span class="muted" style="font-weight:400">${esc(e.agent)}</span></div>
          <div class="tc-body">${esc(String(d.input || '').slice(0, 220))}</div>`;
        break;
      }
      case 'tool.result': {
        el.className = `tool-card ${d.ok ? 'tool-ok' : 'tool-err'}`;
        el.innerHTML = `<div class="tc-head">${d.ok ? '✔' : '✘'} ${esc(d.tool)}
          <span class="muted" style="font-weight:400">${d.latencyMs}ms</span></div>
          ${d.ok ? '' : `<div class="tc-body">${esc(String(d.content || '').slice(0, 300))}</div>`}`;
        break;
      }
      case 'approval.requested': {
        el.className = 'sys-event';
        el.innerHTML = `🛡️ <b style="color:var(--warning)">高危操作待审批</b>: ${esc(d.tool)} — ${esc(String(d.input || '').slice(0, 100))}`;
        break;
      }
      case 'tool.approved': {
        el.className = 'sys-event';
        el.innerHTML = '🛡️ 人工审批通过';
        el.style.color = 'var(--good)';
        break;
      }
      case 'tool.rejected': {
        el.className = 'sys-event';
        el.innerHTML = '🛡️ 人工审批拒绝';
        el.style.color = 'var(--critical)';
        break;
      }
      case 'context.compacted': {
        el.className = 'sys-event';
        el.innerHTML = `🗜 上下文压缩触发(${fmtNum(d.tokensUsed)} / ${fmtNum(d.windowSize)} tokens, 占用 ${Math.round(d.ratio * 100)}%)`;
        el.style.color = 'var(--c7)';
        break;
      }
      case 'run.succeeded': {
        el.className = 'sys-event';
        el.innerHTML = `🎉 运行成功 · 交付物 ${(d.artifacts || []).length} 个`;
        el.style.color = 'var(--good)';
        break;
      }
      case 'run.failed': {
        el.className = 'sys-event';
        el.innerHTML = `💥 运行失败: ${esc(d.reason || '')}`;
        el.style.color = 'var(--critical)';
        break;
      }
      default:
        return;
    }
    eventList.appendChild(el);
    streamBox.scrollTop = streamBox.scrollHeight;
  }

  function renderTasks(detail) {
    const box = document.getElementById('task-list');
    if (!detail.tasks?.length) { box.innerHTML = '<div class="empty small">规划中…</div>'; return; }
    box.innerHTML = detail.tasks.map((t, i) => {
      const color = taskColor(t.id, i);
      return `<div class="task-row">
        <div class="task-ico" style="background:${color}22;color:${color}">${t.approvalGate ? '🛡' : ''}</div>
        <div class="task-name">
          <div class="task-title">${esc(t.title)}</div>
          <div class="task-agent">${esc(agentMap[t.agent]?.name || t.agent)} · ${t.toolCalls} 工具 · ${fmtNum(t.tokens)} tok</div>
        </div>
        <div class="task-state">${stateBadge(t.status)}</div>
      </div>`;
    }).join('');
  }

  function renderStats(detail) {
    // 上下文用量
    const ctxBox = document.getElementById('ctx-list');
    if (!detail.agents?.length) { ctxBox.innerHTML = '<div class="empty small">等待 Agent 启动…</div>'; }
    else {
      ctxBox.innerHTML = detail.agents.map((a) => {
        const ratio = Math.min(a.tokens / 1000, 100) * 0.1; // 演示归一化
        const cls = ratio > 80 ? 'crit' : ratio > 60 ? 'hot' : '';
        return `<div class="mb-8">
          <div class="flex space-between small mb-8" style="margin-bottom:4px">
            <span>${esc(agentMap[a.agent]?.name || a.agent)}</span>
            <span class="mono muted">${fmtNum(a.tokens)} tok · ${a.turns} 轮${a.compactions ? ` · 🗜${a.compactions}` : ''}</span>
          </div>
          <div class="cxt-bar"><div class="cxt-fill ${cls}" style="width:${Math.max(ratio, 2)}%"></div></div>
        </div>`;
      }).join('');
    }
    // Agent 活动
    const agBox = document.getElementById('agent-list');
    if (!detail.agents?.length) { agBox.innerHTML = '<div class="empty small">—</div>'; }
    else {
      agBox.innerHTML = detail.agents.map((a) => `
        <div class="flex space-between small mb-8" style="margin-bottom:6px">
          <span>${esc(agentMap[a.agent]?.name || a.agent)}</span>
          <span class="mono muted">${a.toolCalls} 工具 · ${fmtNum(a.tokens)} tok</span>
        </div>`).join('');
    }
    // Token
    const totalTokens = detail.agents?.reduce((s, a) => s + a.tokens, 0) || 0;
    document.getElementById('run-tokens').textContent = fmtNum(totalTokens);
  }
}
