/**
 * SVG 图表引擎 —— 遵循 dataviz 规范:
 * 细标记/基线锚定/4px 圆角数据端/2px 线/十字线悬浮/图例/状态色与分类色固定语义。
 */
import { fmtNum, esc } from './format.js';

export const COLORS = {
  ink2: '#c3c2b7', ink3: '#898781', grid: '#2c2c2a', axis: '#383835',
  c1: '#3987e5', c2: '#217245', c3: '#199e70', c4: '#c98500',
  good: '#0ca30c', critical: '#d03b3b', warning: '#fab219',
};

function svgEl(tag, attrs) {
  const el = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, v);
  return el;
}

/** 时间序列面积图(多序列, 基线锚定, 十字线悬浮)。 */
export function areaChart(container, { series, width = 560, height = 190, yFmt = fmtNum, stacked = false }) {
  container.innerHTML = '';
  container.classList.add('viz');
  container.style.height = height + 'px';

  const tip = document.createElement('div');
  tip.className = 'viz-tip';
  container.appendChild(tip);

  const svg = svgEl('svg', { viewBox: `0 0 ${width} ${height}`, preserveAspectRatio: 'none' });
  container.appendChild(svg);
  const padL = 44, padR = 10, padT = 12, padB = 22;
  const W = width - padL - padR, H = height - padT - padB;

  const n = series[0]?.data.length || 0;
  let maxY = 1;
  if (!stacked) {
    for (const s of series) for (const p of s.data) maxY = Math.max(maxY, p.y);
  } else {
    for (let i = 0; i < n; i++) {
      let sum = 0;
      for (const s of series) sum += (s.data[i]?.y || 0);
      maxY = Math.max(maxY, sum);
    }
  }
  maxY *= 1.12;

  const x = (i) => padL + (n <= 1 ? W / 2 : (i / (n - 1)) * W);
  const y = (v) => padT + H - (v / maxY) * H;

  // 网格 + Y 轴
  for (let g = 0; g <= 4; g++) {
    const gy = padT + (H / 4) * g;
    svg.appendChild(svgEl('line', {
      x1: padL, x2: width - padR, y1: gy, y2: gy, stroke: COLORS.grid, 'stroke-width': 1,
    }));
    const label = svgEl('text', { x: padL - 7, y: gy + 3.5, 'text-anchor': 'end', 'font-size': 9.5, fill: COLORS.ink3 });
    label.textContent = yFmt(maxY - (maxY / 4) * g);
    svg.appendChild(label);
  }
  // 基线
  svg.appendChild(svgEl('line', {
    x1: padL, x2: width - padR, y1: padT + H, y2: padT + H, stroke: COLORS.axis, 'stroke-width': 1,
  }));

  const areas = series.map((s, si) => {
    let path = `M ${x(0)} ${padT + H} `;
    const pts = [];
    for (let i = 0; i < n; i++) {
      const yy = y(s.data[i]?.y || 0);
      path += `L ${x(i)} ${yy} `;
      pts.push([x(i), yy]);
    }
    path += `L ${x(n - 1)} ${padT + H} Z`;
    return { s, si, pts, path, area: svgEl('path', {
      d: path, fill: s.color, opacity: 0.16, stroke: 'none',
    }), line: svgEl('path', {
      d: pts.map((p, i) => `${i === 0 ? 'M' : 'L'} ${p[0]} ${p[1]}`).join(' '),
      fill: 'none', stroke: s.color, 'stroke-width': 2, 'stroke-linejoin': 'round', 'stroke-linecap': 'round',
    }) };
  });

  // 叠加绘制顺序: 底面积 → 线条(避免堆叠时互相压盖错乱)
  for (const a of areas) svg.appendChild(a.area);
  for (const a of areas) svg.appendChild(a.line);

  // 末端 4px 圆角数据点
  for (const a of areas) {
    if (n > 0) {
      svg.appendChild(svgEl('circle', {
        cx: x(n - 1), cy: a.pts[n - 1][1], r: 4, fill: a.s.color,
        stroke: COLORS.surface || '#1a1a19', 'stroke-width': 2,
      }));
    }
  }

  // 十字线
  const cross = svgEl('line', {
    y1: padT, y2: padT + H, stroke: COLORS.ink3, 'stroke-width': 1, 'stroke-dasharray': '3 3', visibility: 'hidden',
  });
  svg.appendChild(cross);
  const hover = svgEl('rect', {
    x: padL, y: padT, width: W, height: H, fill: 'transparent',
  });
  svg.appendChild(hover);

  hover.addEventListener('mousemove', (e) => {
    const rect = svg.getBoundingClientRect();
    const px = ((e.clientX - rect.left) / rect.width) * width;
    const rel = Math.max(0, Math.min(1, (px - padL) / W));
    const i = Math.round(rel * (n - 1));
    cross.setAttribute('x1', x(i)); cross.setAttribute('x2', x(i));
    cross.setAttribute('visibility', 'visible');
    let html = `<div style="color:${COLORS.ink3};margin-bottom:3px">#${i + 1}</div>`;
    for (const a of areas) {
      const v = a.s.data[i]?.y;
      html += `<div style="display:flex;align-items:center;gap:6px;margin:2px 0">
        <i style="width:8px;height:8px;border-radius:2px;background:${a.s.color};display:inline-block"></i>
        ${esc(a.s.name)}: <b>${v == null ? '—' : yFmt(v)}</b></div>`;
    }
    tip.innerHTML = html;
    tip.style.display = 'block';
    const tr = container.getBoundingClientRect();
    const tx = ((x(i) / width) * tr.width);
    tip.style.left = Math.min(tr.width - 170, Math.max(6, tx + 12)) + 'px';
    tip.style.top = '4px';
  });
  hover.addEventListener('mouseleave', () => {
    cross.setAttribute('visibility', 'hidden');
    tip.style.display = 'none';
  });

  return { svg, destroy() { container.innerHTML = ''; } };
}

/** 环形图(任务状态等)。 */
export function ringChart(container, { segments, size = 108, thickness = 11, centerLabel, centerSub }) {
  container.innerHTML = '';
  const svg = svgEl('svg', { viewBox: `0 0 ${size} ${size}`, width: size, height: size });
  container.appendChild(svg);
  const r = (size - thickness) / 2 - 1;
  const c = 2 * Math.PI * r;
  const cx = size / 2, cy = size / 2;
  const total = segments.reduce((s, x) => s + x.value, 0);
  if (total === 0) {
    svg.appendChild(svgEl('circle', {
      cx, cy, r, fill: 'none', stroke: COLORS.grid, 'stroke-width': thickness,
    }));
    return;
  }
  let offset = 0;
  segments.forEach((seg) => {
    const frac = seg.value / total;
    svg.appendChild(svgEl('circle', {
      cx, cy, r, fill: 'none', stroke: seg.color, 'stroke-width': thickness,
      'stroke-dasharray': `${Math.max(frac * c - 2, 0)} ${c}`,
      'stroke-dashoffset': -offset * c,
      transform: `rotate(-90 ${cx} ${cy})`,
      'stroke-linecap': 'butt',
    }));
    offset += frac;
  });
}

/** Sparkline(迷你面积, KPI 卡)。 */
export function sparkline(container, data, color, width = 92, height = 34) {
  container.innerHTML = '';
  const svg = svgEl('svg', { viewBox: `0 0 ${width} ${height}`, width, height, preserveAspectRatio: 'none' });
  container.appendChild(svg);
  if (!data || data.length < 2) return;
  const max = Math.max(...data, 1);
  const pts = data.map((v, i) => [
    (i / (data.length - 1)) * width,
    height - 2 - (v / max) * (height - 6),
  ]);
  const line = pts.map((p, i) => `${i === 0 ? 'M' : 'L'} ${p[0].toFixed(1)} ${p[1].toFixed(1)}`).join(' ');
  svg.appendChild(svgEl('path', {
    d: `${line} L ${width} ${height} L 0 ${height} Z`, fill: color, opacity: 0.16,
  }));
  svg.appendChild(svgEl('path', {
    d: line, fill: 'none', stroke: color, 'stroke-width': 1.8, 'stroke-linejoin': 'round',
  }));
  svg.appendChild(svgEl('circle', {
    cx: pts[pts.length - 1][0], cy: pts[pts.length - 1][1], r: 2.6, fill: color,
  }));
}

/** 横向条形图(单序列, 同色, 标题命名)。 */
export function barH(container, { items, color = COLORS.c1, height = 26, valueFmt = fmtNum }) {
  container.innerHTML = '';
  const max = Math.max(...items.map((i) => i.value), 1);
  for (const item of items) {
    const row = document.createElement('div');
    row.style.cssText = 'display:flex;align-items:center;gap:10px;margin-bottom:7px;';
    const label = document.createElement('div');
    label.style.cssText = `width:130px;flex:none;font-size:11.5px;color:var(--ink-2);overflow:hidden;text-overflow:ellipsis;white-space:nowrap;`;
    label.textContent = item.label;
    label.title = item.label;
    const track = document.createElement('div');
    track.style.cssText = 'flex:1;background:var(--surface-3);border-radius:4px;height:14px;overflow:hidden;';
    const fill = document.createElement('div');
    fill.style.cssText = `height:100%;width:${Math.max((item.value / max) * 100, 1.5)}%;background:${item.color || color};border-radius:4px;transition:width .5s ease;`;
    track.appendChild(fill);
    const val = document.createElement('div');
    val.style.cssText = 'width:64px;flex:none;text-align:right;font-family:var(--mono);font-size:11px;color:var(--ink-2);';
    val.textContent = valueFmt(item.value);
    row.append(label, track, val);
    container.appendChild(row);
  }
}
