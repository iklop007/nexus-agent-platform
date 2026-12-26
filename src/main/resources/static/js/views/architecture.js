/** 系统架构页 —— 平台总体架构静态呈现(与 docs/architecture.md 一致)。 */
export async function render(view) {
  view.innerHTML = `
  <div class="panel mb-12">
    <div class="panel-head"><div class="panel-title">Nexus 平台总体架构</div></div>
    <div class="arch-flow">↓</div>
    <div class="arch-layer" style="border-color:rgba(57,135,229,0.4)">
      <h4 style="color:var(--accent)">接入层 · Console / OpenAPI / Webhook</h4>
      <div class="grid g-3">
        <div class="arch-box"><b>Web 控制台</b><span>实时事件流(SSE) · 审批门 · 拓扑 · Trace</span></div>
        <div class="arch-box"><b>REST API</b><span>运行/评测/知识库/工件 · RBAC 角色门禁</span></div>
        <div class="arch-box"><b>生产扩展</b><span>Nacos 注册/配置中心 · Sentinel 控制台</span></div>
      </div>
    </div>
    <div class="arch-flow">↓</div>
    <div class="arch-layer" style="border-color:rgba(144,133,233,0.4)">
      <h4 style="color:var(--c7)">编排层 · Planner / Orchestrator / Harness</h4>
      <div class="grid g-3">
        <div class="arch-box"><b>Planner</b><span>Plan-Task 分解 · Leader 定制化规划</span></div>
        <div class="arch-box"><b>Orchestrator</b><span>拓扑调度 · 并行波次 · 审批门 · 恢复级联(重试→REPLAN)</span></div>
        <div class="arch-box"><b>Harness</b><span>Agent 定义/能力集/模型绑定 · 最小权限</span></div>
      </div>
    </div>
    <div class="arch-flow">↓</div>
    <div class="arch-layer" style="border-color:rgba(25,158,112,0.4)">
      <h4 style="color:var(--c3)">运行时层 · Agent Runtime / Context / Security / Tools</h4>
      <div class="grid g-4">
        <div class="arch-box"><b>Agent Runtime</b><span>ReAct 工具循环 · 轮次/中断/恢复</span></div>
        <div class="arch-box"><b>上下文管理</b><span>预算追踪 · 自动压缩 · 状态记忆</span></div>
        <div class="arch-box"><b>安全隔离</b><span>沙箱收敛 · 路径穿越防护 · 脱敏 · RBAC</span></div>
        <div class="arch-box"><b>工具系统</b><span>8 个确定性/受限工具 · JSON Schema · 风险分级</span></div>
      </div>
    </div>
    <div class="arch-flow">↓</div>
    <div class="arch-layer" style="border-color:rgba(217,89,38,0.4)">
      <h4 style="color:var(--c2)">模型网关 · 知识工程 · 确定性执行</h4>
      <div class="grid g-3">
        <div class="arch-box"><b>LLM 网关</b><span>模型路由链 · Sentinel 限流/熔断 · 重试退避 · 降级兜底 · Token 计量</span></div>
        <div class="arch-box"><b>Provider 适配</b><span>Claude Messages API · OpenAI 兼容 · 确定性仿真大脑(评测/CI)</span></div>
        <div class="arch-box"><b>知识工程 + 确定性工具</b><span>TF-IDF 检索 · SQL 引擎 · 静态扫描 · javac 真机测试</span></div>
      </div>
    </div>
    <div class="arch-flow">↓</div>
    <div class="arch-layer" style="border-color:rgba(137,135,129,0.4)">
      <h4 style="color:var(--ink-3)">基础设施层 · 可观测性 / 状态 / 评测</h4>
      <div class="grid g-3">
        <div class="arch-box"><b>可观测性</b><span>事件溯源(JSONL) · Span 追踪 · 指标(Prometheus) · SSE</span></div>
        <div class="arch-box"><b>状态与恢复</b><span>状态机 · 检查点 · 崩溃重启恢复 · 混沌工程验证</span></div>
        <div class="arch-box"><b>评测中心</b><span>基准集 · 规则化 Judge · 质量门禁(LLM-Judge 可扩展)</span></div>
      </div>
    </div>
  </div>

  <div class="grid g-2">
    <div class="panel">
      <div class="panel-head"><div class="panel-title">与主流开源 Agent 项目的定位对比</div></div>
      <table class="table">
        <thead><tr><th>维度</th><th>Nexus</th><th>LangGraph / AutoGen / 各类框架</th></tr></thead>
        <tbody>
          <tr><td>Runtime</td><td><b>自研</b> ReAct 引擎(虚拟线程池调度)</td><td>依赖框架运行时</td></tr>
          <tr><td>工具循环契约</td><td>统一多 Provider 消息协议(与 Messages API 对齐)</td><td>框架私有抽象</td></tr>
          <tr><td>状态与恢复</td><td>事件溯源 + 检查点 + 恢复级联(重试/REPLAN)</td><td>checkpointer 为主</td></tr>
          <tr><td>可靠性</td><td>Sentinel 熔断限流 + 模型路由降级 + 混沌验证</td><td>较少内建</td></tr>
          <tr><td>安全</td><td>沙箱/审批门/RBAC/脱敏 全链路</td><td>视宿主而定</td></tr>
          <tr><td>评测</td><td>内置基准集 + 确定性 Judge(可复现)</td><td>需自行搭建</td></tr>
        </tbody>
      </table>
    </div>
    <div class="panel">
      <div class="panel-head"><div class="panel-title">技术选型</div></div>
      <div class="code-block" style="max-height:340px">Java 17 · Spring Boot 3.3 · Spring Cloud Alibaba
├─ Sentinel     进程内限流/熔断/降级(LLM 网关治理)
├─ Nacos        服务注册/配置中心(生产扩展, 本地零依赖关闭)
├─ Actuator + Prometheus   指标暴露
前端: 原生 ES Module + SVG(免构建, 零 npm 依赖)
持久化: 事件溯源 JSONL(生产可演进 Kafka + 关系库)
模型: Claude Messages API / OpenAI 兼容 / 本地确定性大脑</div>
    </div>
  </div>`;
}
