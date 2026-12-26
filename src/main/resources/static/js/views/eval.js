/** 评测中心: 基准用例 + 执行评测 + 报告(分数环 + 逐项明细)。 */
import { api } from '../api.js';
import { esc, fmtDuration, fmtTime } from '../format.js';
import { ringChart, COLORS } from '../charts.js';

let timer = null;

export function destroy() {
  if (timer) { clearInterval(timer); timer = null; }
}

export async function render(view) {
  destroy();
  view.innerHTML = '';
  const [cases, reports] = await Promise.all([
    api.get('/api/evals/cases'),
    api.get('/api/evals/runs'),
  ]);

  view.innerHTML = `
  <div class="grid g-3 mb-12">
    ${cases.map((c) => `
    <div class="panel">
      <div class="flex space-between mb-8">
        <span class="panel-title" style="margin:0">${esc(c.name)}</span>
        <label class="flex flex-center gap-8 small" style="cursor:pointer">
          <input type="checkbox" class="eval-case" value="${esc(c.id)}" checked>
        </label>
      </div>
      <div class="small muted mb-8">${esc(c.description)}</div>
      <div class="msg-text" style="border-radius:8px;font-size:11.5px;max-height:88px;overflow:auto">${esc(c.requirement)}</div>
      <div class="mt-8"><span class="badge b-blue">${c.checkCount} 项检查</span></div>
    </div>`).join('')}
  </div>
  <div class="panel mb-12">
    <div class="panel-head">
      <div class="panel-title">执行评测(确定性 Judge · 可复现; 真实模式可扩展 LLM-as-Judge)</div>
      <button class="btn btn-primary" id="eval-run">▶ 运行全部基准</button>
    </div>
    <div id="eval-running" class="small muted" hidden>评测运行中 — 每个用例驱动一次完整编排流水线(自动审批模式), 请稍候…</div>
  </div>
  <div class="grid g-3" id="eval-reports">
    ${reports.slice().reverse().map(reportCard).join('') || '<div class="empty" style="grid-column:1/-1">暂无评测报告</div>'}
  </div>`;

  document.getElementById('eval-run').addEventListener('click', async () => {
    const ids = [...document.querySelectorAll('.eval-case:checked')].map((c) => c.value);
    if (!ids.length) return;
    const btn = document.getElementById('eval-run');
    btn.disabled = true;
    document.getElementById('eval-running').hidden = false;
    try {
      await api.post('/api/evals/run', { caseIds: ids });
      let count = 0;
      timer = setInterval(async () => {
        const rs = await api.get('/api/evals/runs');
        document.getElementById('eval-reports').innerHTML =
          rs.slice().reverse().map(reportCard).join('');
        const expected = ids.length;
        if (rs.length >= reports.length + expected) {
          clearInterval(timer);
          btn.disabled = false;
          document.getElementById('eval-running').hidden = true;
        }
      }, 2500);
    } catch (e) {
      btn.disabled = false;
      document.getElementById('eval-running').hidden = true;
      alert('启动评测失败: ' + e.message + '(需要 operator 角色)');
    }
  });
}

function reportCard(r) {
  const passed = r.checks.filter((c) => c.pass).length;
  return `
  <div class="panel">
    <div class="flex gap-12 flex-center mb-12">
      <div class="ring-wrap">
        <div id="ring-${r.id}"></div>
        <div class="ring-label">
          <span class="ring-value" style="color:${r.passed ? 'var(--good)' : 'var(--critical)'}">${Math.round(r.score * 100)}</span>
          <span class="ring-caption">${passed}/${r.checks.length} 通过</span>
        </div>
      </div>
      <div class="grow">
        <div style="font-weight:650">${esc(r.caseName)}</div>
        <div class="small muted mt-8">${fmtTime(r.startedAt)} · ${fmtDuration(r.durationMs)}</div>
        <div class="small muted">运行: <a class="link" href="#/runs/${esc(r.runId)}">${esc(r.runId)}</a></div>
        <div class="mt-8">${r.passed ? '<span class="badge b-good">✓ 通过</span>' : '<span class="badge b-crit">✕ 未通过</span>'}</div>
      </div>
    </div>
    <div>
      ${r.checks.map((c) => `
      <div class="flex gap-8 small mb-8" style="margin-bottom:5px">
        <span style="color:${c.pass ? 'var(--good)' : 'var(--critical)'};width:14px">${c.pass ? '✓' : '✕'}</span>
        <span style="width:150px;flex:none;color:var(--ink-2)">${esc(c.name)}</span>
        <span class="muted grow" style="text-align:right;font-size:10.5px" title="${esc(c.detail || '')}">${esc(String(c.detail || '').slice(0, 42))}</span>
      </div>`).join('')}
    </div>
  </div>`;
}

/** 渲染后初始化分数环(由 render 调用后执行)。 */
export function afterRender() {
  document.querySelectorAll('[id^="ring-"]').forEach((el) => {
    const score = parseFloat(el.closest('.panel')?.querySelector('.ring-value')?.textContent) || 0;
    ringChart(el, {
      segments: [
        { value: score, color: score >= 100 ? COLORS.good : COLORS.critical },
        { value: 100 - score, color: '#2c2c2a' },
      ],
    });
  });
}
