/** 总览仪表盘: KPI + 时序图 + 模型用量 + 最近运行。 */
import { api } from '../api.js';
import { areaChart, ringChart, sparkline, barH, COLORS } from '../charts.js';
import { fmtNum, fmtTime, fmtDuration, stateBadge, pct, esc } from '../format.js';

export async function render(view) {
  view.innerHTML = '';
  const data = await api.get('/api/platform/overview');

  const runSeries = data.series.map((p) => p.runs);
  const tokenSeries = data.series.map((p) => p.tokens);
  const toolSeries = data.series.map((p) => p.toolCalls);
  const successRate = data.runsTotal > 0
    ? data.runsSucceeded / data.runsTotal : 0;

  view.innerHTML = `
  <div class="grid g-4 mb-12">
    <div class="kpi">
      <div class="kpi-label">运行总数 <span class="dot ${data.runsRunning > 0 ? 'dot-run' : 'dot-idle'}"></span></div>
      <div class="kpi-value">${fmtNum(data.runsTotal)}</div>
      <div class="kpi-sub">${data.runsRunning} 运行中 · ${data.runsSucceeded} 成功 · ${data.runsFailed} 失败</div>
      <div class="kpi-spark" id="spark-runs"></div>
    </div>
    <div class="kpi">
      <div class="kpi-label">运行成功率</div>
      <div class="kpi-value">${pct(successRate)}</div>
      <div class="kpi-sub">评测门禁与恢复策略保障</div>
      <div class="kpi-spark" id="spark-success"></div>
    </div>
    <div class="kpi">
      <div class="kpi-label">Token 消耗</div>
      <div class="kpi-value">${fmtNum(data.tokensTotal)}</div>
      <div class="kpi-sub">跨 ${data.models.length} 个模型计量</div>
      <div class="kpi-spark" id="spark-tokens"></div>
    </div>
    <div class="kpi">
      <div class="kpi-label">模型调用延迟 P95</div>
      <div class="kpi-value">${data.latencyP95}ms</div>
      <div class="kpi-sub">P50 ${data.latencyP50}ms · 工具调用 ${fmtNum(data.toolCallsTotal)} 次</div>
      <div class="kpi-spark" id="spark-tools"></div>
    </div>
  </div>

  <div class="grid g-3-2 mb-12">
    <div class="panel">
      <div class="panel-head">
        <div class="panel-title">运行与消耗趋势(近 60 分钟)</div>
        <div class="viz-legend">
          <span><i style="background:${COLORS.c1}"></i>运行</span>
          <span><i style="background:${COLORS.good}"></i>成功</span>
          <span><i style="background:${COLORS.critical}"></i>失败</span>
        </div>
      </div>
      <div id="chart-runs"></div>
    </div>
    <div class="panel">
      <div class="panel-head"><div class="panel-title">模型用量分布(Token)</div></div>
      <div id="chart-models"></div>
    </div>
  </div>

  <div class="grid g-2 mb-12">
    <div class="panel">
      <div class="panel-head"><div class="panel-title">Token 消耗趋势</div></div>
      <div id="chart-tokens"></div>
    </div>
    <div class="panel">
      <div class="panel-head"><div class="panel-title">工具调用趋势</div></div>
      <div id="chart-tools"></div>
    </div>
  </div>

  <div class="panel">
    <div class="panel-head">
      <div class="panel-title">最近运行</div>
      <a class="link small" href="#/runs">查看全部 →</a>
    </div>
    <table class="table">
      <thead><tr><th>运行</th><th>场景</th><th>状态</th><th>耗时</th><th>创建时间</th><th>降级</th></tr></thead>
      <tbody id="recent-runs"><tr><td colspan="6" class="empty">加载中…</td></tr></tbody>
    </table>
  </div>`;

  sparkline(document.getElementById('spark-runs'), runSeries, COLORS.c1);
  sparkline(document.getElementById('spark-success'), data.series.map((p) => p.success), COLORS.good);
  sparkline(document.getElementById('spark-tokens'), tokenSeries, COLORS.c3);
  sparkline(document.getElementById('spark-tools'), toolSeries, COLORS.c4);

  areaChart(document.getElementById('chart-runs'), {
    height: 210,
    series: [
      { name: '运行', color: COLORS.c1, data: data.series.map((p) => ({ y: p.runs })) },
      { name: '成功', color: COLORS.good, data: data.series.map((p) => ({ y: p.success })) },
      { name: '失败', color: COLORS.critical, data: data.series.map((p) => ({ y: p.fail })) },
    ],
  });
  areaChart(document.getElementById('chart-tokens'), {
    height: 150,
    series: [{ name: 'Tokens', color: COLORS.c3, data: data.series.map((p) => ({ y: p.tokens })) }],
  });
  areaChart(document.getElementById('chart-tools'), {
    height: 150,
    series: [{ name: '工具调用', color: COLORS.c4, data: data.series.map((p) => ({ y: p.toolCalls })) }],
  });

  barH(document.getElementById('chart-models'), {
    items: data.models.map((m) => ({
      label: m.model,
      value: m.inputTokens + m.outputTokens,
    })),
  });

  const runs = await api.get('/api/runs');
  const tbody = document.getElementById('recent-runs');
  tbody.innerHTML = runs.slice(0, 8).map((r) => `
    <tr style="cursor:pointer" onclick="location.hash='#/runs/${r.id}'">
      <td class="mono">${esc(r.id)}</td>
      <td>${esc(r.scenarioName)}</td>
      <td>${stateBadge(r.state)}</td>
      <td class="num">${fmtDuration(r.durationMs)}</td>
      <td class="num">${fmtTime(r.createdAt)}</td>
      <td class="num">${r.degradedEvents > 0 ? `<span class="badge b-ser">${r.degradedEvents} 次</span>` : '<span class="muted">—</span>'}</td>
    </tr>`).join('') || '<tr><td colspan="6" class="empty">暂无运行记录</td></tr>';
}
