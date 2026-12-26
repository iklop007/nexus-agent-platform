/** 知识库: 文档目录 + TF-IDF 检索演示。 */
import { api } from '../api.js';
import { esc } from '../format.js';

export async function render(view) {
  view.innerHTML = '';
  const docs = await api.get('/api/knowledge');

  view.innerHTML = `
  <div class="grid g-1-2 mb-12" style="align-items:start">
    <div class="panel">
      <div class="panel-head"><div class="panel-title">企业知识库(TF-IDF 索引 · ${docs.length} 篇)</div></div>
      <div id="doc-list">
        ${docs.map((d) => `
        <div class="task-row" style="cursor:pointer" data-doc="${d.id}">
          <div class="task-ico" style="background:var(--accent-dim);color:var(--accent)">📄</div>
          <div class="task-name">
            <div class="task-title">${esc(d.title)}</div>
            <div class="task-agent">${esc(d.excerpt)}</div>
          </div>
          <span class="badge b-blue">${esc(d.category)}</span>
        </div>`).join('')}
      </div>
    </div>
    <div class="panel">
      <div class="panel-head"><div class="panel-title">检索演示</div></div>
      <div class="flex gap-8 mb-12">
        <input class="input grow" id="kb-query" placeholder="输入查询, 如: 凌晨大额交易的拦截阈值" value="反欺诈 阈值 大额交易">
        <button class="btn btn-primary" id="kb-search-btn">检索</button>
      </div>
      <div id="kb-results"><div class="empty small">输入关键词体验 TF-IDF 全文检索<br>(Agent 的 kb_search 工具使用同一引擎)</div></div>
    </div>
  </div>
  <div class="panel" id="doc-detail" hidden>
    <div class="panel-head"><div class="panel-title" id="doc-title"></div><button class="btn btn-ghost btn-sm" id="doc-close">关闭</button></div>
    <div id="doc-content" class="msg-text" style="border-radius:8px"></div>
  </div>`;

  const showDoc = async (id) => {
    const d = await api.get(`/api/knowledge/${id}`);
    document.getElementById('doc-detail').hidden = false;
    document.getElementById('doc-title').textContent = `${d.title} [${d.category}]`;
    document.getElementById('doc-content').textContent = d.content;
    document.getElementById('doc-detail').scrollIntoView({ behavior: 'smooth' });
  };
  document.getElementById('doc-close').addEventListener('click', () => {
    document.getElementById('doc-detail').hidden = true;
  });
  document.querySelectorAll('[data-doc]').forEach((row) => {
    row.addEventListener('click', () => showDoc(row.dataset.doc));
  });

  const search = async () => {
    const q = document.getElementById('kb-query').value.trim();
    if (!q) return;
    const res = await api.post('/api/knowledge/search', { query: q, topK: 5 });
    const box = document.getElementById('kb-results');
    box.innerHTML = res.hits.map((h) => `
      <div class="tool-card tool-ok" style="margin-left:0;cursor:pointer" data-doc="${h.id}">
        <div class="tc-head">${esc(h.title)} <span class="badge b-blue" style="margin-left:6px">${esc(h.category)}</span>
          <span class="muted" style="font-weight:400">相关度 ${h.score}</span></div>
        <div class="tc-body" style="color:var(--ink-2)">${esc(h.snippet)}</div>
      </div>`).join('') || '<div class="empty small">无结果</div>';
    box.querySelectorAll('[data-doc]').forEach((el) => {
      el.addEventListener('click', () => showDoc(el.dataset.doc));
    });
  };
  document.getElementById('kb-search-btn').addEventListener('click', search);
  document.getElementById('kb-query').addEventListener('keydown', (e) => { if (e.key === 'Enter') search(); });
}
