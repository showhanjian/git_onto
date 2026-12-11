from pathlib import Path

p = Path(r'D:/My_play/业务本体mcp研究/docs/业务本体融合技术方案.html')
s = p.read_text(encoding='utf-8')

start_marker = '<div data-page-node-id="SKILL-CHAPTER" class="tech">'
end_marker = '<div data-page-node-id="NTdXQpcuwBDjP0Ju9TMCUQ" class="tech">'
i = s.index(start_marker)
j = s.index(end_marker)
assert i < j

new = '''<div data-page-node-id="SKILL-CHAPTER" class="tech">
<h2 data-page-node-id="OzVN9V5nVGz5GwhWvPZrtn" style="font-size:20px">三、能力发现与上下文驱动规划：</h2>
<p data-page-node-id="CH3-LEAD" class="lead2"><b data-page-node-id="CH3-LEAD-B" style="color:#2F5496;font-size:14px">不预置固定流程：Agent 先经 MCP 发现能力，再由 T1 取得含流程的上下文，据此自主规划，最后按需调用 T2 / T3。</b> 流程知识由 T1 事理层提供，是唯一流程源；硬治理固化在工具契约内，宿主不另设编排层。</p>

<h3 data-page-node-id="CH3-H3-1" style="font-size:16px">1-运行时链路（四环）</h3>
<figure data-page-node-id="CH3-FIG" style="margin:12px 0 18px;width:100%">
<svg data-page-node-id="CH3-SVG" viewBox="0 0 1040 262" xmlns="http://www.w3.org/2000/svg" style="width:100%;height:auto;display:block;border:1px solid var(--line);border-radius:8px;background:#fff">
<g data-page-node-id="CH3-G" font-family="system-ui,-apple-system,'PingFang SC','Microsoft YaHei',sans-serif">
<defs data-page-node-id="CH3-DEFS">
<marker data-page-node-id="CH3-MARKER" id="discArr" viewBox="0 0 10 10" refX="9" refY="5" markerWidth="6" markerHeight="6" orient="auto-start-reverse"><path data-page-node-id="CH3-MARKERP" d="M0 0L10 5L0 10z" fill="#94a3b8"></path></marker>
</defs>
<text data-page-node-id="CH3-T1" x="30" y="28" font-size="14" font-weight="600" fill="#1f2328">能力发现与上下文驱动规划</text>
<text data-page-node-id="CH3-T2" x="30" y="46" font-size="11" fill="#64748b">流程来自 T1 语义包，不来自预置编排；治理固化在工具内</text>

<g data-page-node-id="CH3-B1"><rect x="40" y="76" width="190" height="64" rx="8" fill="#f3f0ff" stroke="#7c6bd6" stroke-width="1"></rect><text x="135" y="100" font-size="13" font-weight="600" fill="#3c3489" text-anchor="middle">① 能力发现</text><text x="135" y="122" font-size="11" fill="#5b52a8" text-anchor="middle">MCP 原语列举</text></g>
<g data-page-node-id="CH3-B2"><rect x="290" y="76" width="190" height="64" rx="8" fill="#e9f6ef" stroke="#2f9e75" stroke-width="1"></rect><text x="385" y="100" font-size="13" font-weight="600" fill="#085041" text-anchor="middle">② T1 上下文</text><text x="385" y="122" font-size="11" fill="#2f9e75" text-anchor="middle">含事理流程</text></g>
<g data-page-node-id="CH3-B3"><rect x="540" y="76" width="190" height="64" rx="8" fill="#f3f0ff" stroke="#7c6bd6" stroke-width="1"></rect><text x="635" y="100" font-size="13" font-weight="600" fill="#3c3489" text-anchor="middle">③ LLM 规划</text><text x="635" y="122" font-size="11" fill="#5b52a8" text-anchor="middle">据语义包决策</text></g>
<g data-page-node-id="CH3-B4"><rect x="790" y="76" width="190" height="64" rx="8" fill="#eaf3fd" stroke="#3b82c4" stroke-width="1"></rect><text x="885" y="100" font-size="13" font-weight="600" fill="#0c447c" text-anchor="middle">④ T2 / T3</text><text x="885" y="122" font-size="11" fill="#3b82c4" text-anchor="middle">按需取数执行</text></g>

<line x1="232" y1="108" x2="286" y2="108" stroke="#94a3b8" stroke-width="1.5" marker-end="url(#discArr)"></line>
<line x1="482" y1="108" x2="536" y2="108" stroke="#94a3b8" stroke-width="1.5" marker-end="url(#discArr)"></line>
<line x1="732" y1="108" x2="786" y2="108" stroke="#94a3b8" stroke-width="1.5" marker-end="url(#discArr)"></line>

<rect x="40" y="180" width="940" height="52" rx="8" fill="#f0f9f5" stroke="#2f9e75" stroke-width="1"></rect>
<text x="510" y="200" font-size="12" font-weight="600" fill="#085041" text-anchor="middle">治理固化在工具契约内，与编排层无关</text>
<text x="510" y="219" font-size="11" fill="#2f9e75" text-anchor="middle">T2 五道闸门 + fail-closed　·　T3 权限裁定 + 字段校验 + 幂等</text>
</g>
</svg>
<figcaption data-page-node-id="CH3-CAP" style="text-align:center;font-size:11px;color:var(--muted);margin-top:6px">图 1　能力发现 → T1 上下文（含流程）→ LLM 自主规划 → T2/T3 按需执行；治理固化在工具内。</figcaption>
</figure>

<table data-page-node-id="CH3-TBL1">
<thead><tr><th style="width:14%">环节</th><th style="width:38%">做什么</th><th style="width:48%">依据 / 质量源</th></tr></thead>
<tbody>
<tr><td><b>① 能力发现</b></td><td>经 MCP Client 列举 <code>tools / resources / prompts</code>，读取各工具的 description 与 inputSchema</td><td>MCP 标准原语；<b>工具描述即能力自发现的依据</b></td></tr>
<tr><td><b>② 上下文（含流程）</b></td><td>调用 <code>Context_Discover(intent)</code>，取得事实 / 事理 / 行动三层语义包；事理层含状态迁移、前置条件、动作契约</td><td><b>T1 语义包 = 唯一流程源</b>，LLM 的识别理解与规划只依据它，不臆造 IRI 或流程</td></tr>
<tr><td><b>③ 自主规划</b></td><td>LLM 基于语义包判定纯查询 / 写入、决定调用顺序与所需能力，不依赖预置分支规则</td><td>三层语义认知；规划质量取决于语义包完备度与工具描述质量</td></tr>
<tr><td><b>④ 按需执行</b></td><td>取数走 <code>Instances_Query(sparql)</code>（五道闸门治理后直查业务库）；写入走 <code>Action_Control(tool, params)</code>（工具裁定权限与合规）</td><td>工具契约内建治理；过程留痕由工具调用日志与闸门拦截记录承担</td></tr>
</tbody>
</table>

<h3 data-page-node-id="CH3-H3-2" style="font-size:16px">2-工具契约：能力发现的质量源头</h3>
<p data-page-node-id="CH3-P2" class="small">取消编排层后，「什么情况该用我」由每个工具自描述承担。description 与 inputSchema 的完备度，直接决定 Agent 能否正确发现并调用能力。</p>
<table data-page-node-id="CH3-TBL2">
<thead><tr><th style="width:20%">工具</th><th style="width:34%">description 应自述</th><th style="width:24%">自发现判断点</th><th style="width:22%">内建治理（不依赖编排层）</th></tr></thead>
<tbody>
<tr><td><b>T1 Context_Discover</b></td><td>返回事实 / 事理 / 行动三层语义包，是任何请求的认知起点</td><td>需要理解业务对象、规则、流程、能力时</td><td>语义包结构固定；IRI 白名单的唯一来源</td></tr>
<tr><td><b>T2 Instances_Query</b></td><td>按本体 IRI 生成 SPARQL，只读查询业务实例，返回治理后结果</td><td>需要实际数据、统计、状态核对时</td><td>五道闸门：语法 → IRI 白名单 → Ontop 子集 → guard 注入 → 参数化；任一不过 fail-closed</td></tr>
<tr><td><b>T3 Action_Control</b></td><td>按行动层动作契约执行写入 / 状态变更，统一多源工具通道</td><td>需要执行动作、改变业务状态时</td><td>权限裁定 + 字段级校验 + 幂等控制</td></tr>
</tbody>
</table>
<div data-page-node-id="CH3-NOTE1" class="tn crit"><b>新的单点依赖：</b>工具描述质量成为引导质量的关键。description 必须明确「适用场景 / 输入输出 / 前置条件 / 拒绝条件」四项，缺项会导致自主发现失效或误调。</div>

<h3 data-page-node-id="CH3-H3-3" style="font-size:16px">3-prompts 定位与治理边界</h3>
<p data-page-node-id="CH3-P3" class="small"><b>prompts 的新角色：</b>由「作业流程模板」转为「元能力说明」——如何解读三层语义包、T2 查询与 T3 写入的判定要点、输出格式约定。它由用户触发或 Host 注入，属软引导，不参与硬治理。</p>
<table data-page-node-id="CH3-TBL3">
<thead><tr><th style="width:24%">维度</th><th style="width:38%">治理落点</th><th style="width:38%">与编排层的关系</th></tr></thead>
<tbody>
<tr><td><b>T2 闸门</b></td><td>IRI 白名单来自本体定义；LLM 即使跳过 T1 直接生成 SPARQL，越界 IRI 仍被拦截</td><td>独立固化在工具内，不依赖调用顺序</td></tr>
<tr><td><b>T3 权限</b></td><td>依据本体 ODRL 策略，在工具内部完成裁定</td><td>独立固化在工具内，与是否经过规划环节无关</td></tr>
<tr><td><b>fail-closed</b></td><td>任一闸门不过即拒绝执行，是工具行为</td><td>独立固化在工具内，非流程行为</td></tr>
</tbody>
</table>
<div data-page-node-id="CH3-NOTE2" class="tn ok"><b>结论与代价：</b>取消固定流程后，安全底线不变——治理与编排层无关；损失的是路径确定性（同一请求可有多种合法路径，依赖 LLM 质量），换取的是能力发现灵活性。可观测性来源随之改变：由「流程走到哪一步」变为「工具调用日志 + 闸门拦截记录」。这是明确的工程取舍，不是治理退化。</div>
</div>

'''

s2 = s[:i] + new + s[j:]
p.write_text(s2, encoding='utf-8')
print('replaced chars:', len(s) - len(s2))
print('new chapter lines:', new.count(chr(10)))
