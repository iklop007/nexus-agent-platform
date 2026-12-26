/** 格式化与通用渲染工具。 */

export const esc = (s) => String(s ?? '')
  .replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
  .replaceAll('"', '&quot;');

export function fmtNum(n) {
  if (n == null || isNaN(n)) return '—';
  if (Math.abs(n) >= 1e9) return (n / 1e9).toFixed(2) + 'B';
  if (Math.abs(n) >= 1e6) return (n / 1e6).toFixed(2) + 'M';
  if (Math.abs(n) >= 1e4) return (n / 1e3).toFixed(1) + 'K';
  return String(Math.round(n * 100) / 100);
}

export function fmtTime(ts) {
  if (!ts) return '';
  const d = new Date(ts);
  return d.toLocaleTimeString('zh-CN', { hour12: false });
}

export function fmtDuration(ms) {
  if (ms == null) return '';
  if (ms < 1000) return ms + 'ms';
  if (ms < 60000) return (ms / 1000).toFixed(1) + 's';
  return Math.floor(ms / 60000) + 'm ' + Math.round((ms % 60000) / 1000) + 's';
}

export function pct(x) {
  return x == null ? '—' : Math.round(x * 1000) / 10 + '%';
}

const STATE_BADGE = {
  SUCCEEDED: 'b-good',
  FAILED: 'b-crit',
  CANCELLED: 'b-gray',
  RUNNING: 'b-blue',
  WAITING_APPROVAL: 'b-warn',
  CREATED: 'b-gray',
  PENDING: 'b-gray',
};

const STATE_LABEL = {
  SUCCEEDED: '成功', FAILED: '失败', CANCELLED: '已取消',
  RUNNING: '运行中', WAITING_APPROVAL: '待审批', CREATED: '已创建', PENDING: '待执行',
};

const STATE_DOT = {
  SUCCEEDED: 'dot-ok', FAILED: 'dot-crit', CANCELLED: 'dot-idle',
  RUNNING: 'dot-run', WAITING_APPROVAL: 'dot-warn', CREATED: 'dot-idle', PENDING: 'dot-idle',
};

const STATE_ICON = {
  SUCCEEDED: '✓', FAILED: '✕', CANCELLED: '–', RUNNING: '●',
  WAITING_APPROVAL: '!', CREATED: '○', PENDING: '○',
};

export function stateBadge(state) {
  return `<span class="badge ${STATE_BADGE[state] || 'b-gray'}">${STATE_ICON[state] || ''} ${STATE_LABEL[state] || state}</span>`;
}

export function stateDot(state) {
  return `<span class="dot ${STATE_DOT[state] || 'dot-idle'}"></span>`;
}

export function riskBadge(risk) {
  const map = {
    READ_ONLY: ['b-aqua', '只读'],
    WRITE: ['b-warn', '写入'],
    DANGEROUS: ['b-crit', '高危'],
  };
  const [cls, label] = map[risk] || ['b-gray', risk];
  return `<span class="badge ${cls}">${label}</span>`;
}

export function modelBadge(model) {
  if (!model) return '';
  const cls = model.startsWith('claude') ? 'b-violet' : (model === 'deterministic' ? 'b-gray' : 'b-orange');
  return `<span class="badge ${cls}">${model}</span>`;
}

export function agentColor(id) {
  let h = 0;
  for (const c of id) h = (h * 31 + c.charCodeAt(0)) % 100000;
  const hue = (h % 360);
  return `hsl(${hue} 45% 60%)`;
}

export function toast(message, kind = '') {
  const root = document.getElementById('toast-root');
  const el = document.createElement('div');
  el.className = `toast ${kind}`;
  el.textContent = message;
  root.appendChild(el);
  setTimeout(() => { el.style.opacity = '0'; el.style.transition = 'opacity .4s'; }, 3400);
  setTimeout(() => el.remove(), 3900);
}
