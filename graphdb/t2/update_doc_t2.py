# -*- coding: utf-8 -*-
"""把《业务本体融合技术方案》的 T2 章节按 v2 闸门口径重写，并同步交叉引用。
一次性脚本；执行前已备份 docs/业务本体融合技术方案_备份_20261213_更新T2前.html
**已执行，勿重跑**：脚本内的锚点与替换文本对应「三道闸门」旧口径，重跑会把文档回退到本次修订前。
"""
import io
import re

P = "docs/业务本体融合技术方案.html"
h = io.open(P, encoding="utf-8").read()
lines = h.split("\n")

# ---- 定位与断言 ---------------------------------------------------------
def find(sub, start=0):
    idx = h.find(sub, start)
    assert idx >= 0, "未找到锚点: %s" % sub[:60]
    return idx

i_h3 = next(i for i, l in enumerate(lines) if "3-T2实例查询引擎" in l)
i_end = next(i for i, l in enumerate(lines) if "T2 的确定性与能力边界" in l)
assert i_h3 < i_end, "T2 章节区间异常"
print("T2 章节行号: %d - %d" % (i_h3 + 1, i_end + 1))

NEW = '''<h3 style="font-size:18px">3-T2实例查询引擎 · Instances_Query(template_id, slots) → 按本体语义取实例，经准入与登记后返回</h3>
<table>
<tbody>
<tr><td style="width:16%"><b>输入</b></td><td><code>template_id</code> + <code>slots</code>：模板 ID 与槽位值（如 <code>threshold</code>、<code>project_code</code>），LLM 依 T1 语义包选定模板并填槽；调用者凭证由宿主在 MCP 边界注入，服务端据 <code>user_id + token_jti</code> 解析角色，请求体中的 role 一律不认。<b>试点期不接受自由 SPARQL 串</b>——自由生成待模板库覆盖稳定后再开，且必须带「500 且含 <code>not supported yet</code> 即改写重试」的错误码回归</td></tr>
<tr><td><b>消费 ttl 部分</b></td><td>事实层类/属性（QL 子集）、SKOS <code>notation</code> 物理列名（v4 实测 35 条）、SHACL 跨字段/跨实例约束，以及<b>模板注册表</b>（谓词集、槽位类型、范围变量）——对应 <code>ql_class</code> / <code>r2rml_mapping</code>（导出给 Ontop）+ <code>guard_sparql_tpl</code> + 模板注册表</td></tr>
<tr><td><b>标准运行流程</b></td><td>五段链路（任一不过即 fail-closed）：<b>① 模板注册期准入（离线）</b>：模板 SPARQL 固定，谓词集须 ⊆ 属性组声明、<code>scope_var</code> 必须存在；含不可重写构造（<code>SERVICE</code> / 属性路径 / 聚合 / <code>EXISTS</code>）即拒绝注册——可重写性在此一次性判定，运行期不再判；<b>② 令牌解析</b>：服务端据 <code>user_id + token_jti</code> 取角色；<b>③ 角色准入</b>：仅 <code>role-A</code>（项目负责人）/ <code>role-B</code>（管理者）可查，出纳与审计员走各自独立通道；<b>④ 事前登记</b>：先写 <code>register</code> 事件（<code>reg_no</code> / 计划摘要），再执行，越权与伪造令牌同样留痕；<b>⑤ 槽位注入与执行</b>：模板实例化（槽位强类型，范围按开关注入 <code>VALUES</code>），交同 JVM 内嵌 Ontop 引擎按映射重写 SQL、经 JDBC 直查业务 MySQL，数据零搬运；结果写 <code>result</code> 事件并入哈希链，返回后二次校验防映射漂移</td></tr>
<tr><td><b>输出</b></td><td>实例结果集（只读）+ <code>reg_no</code>（登记号，可回指留痕）。映射导出文件由 GraphDB 的 <code>ql_class</code> / <code>r2rml_mapping</code> 生成，Ontop 运行时不查定义库</td></tr>
</tbody>
</table>

<div class="tn crit"><b>本节已按原型实测修订（2026-12-13，CR-T2-GATE-002）。</b>闸门口径由「运行期三道 AST 校验」改为「模板注册期准入 + 运行期角色准入 + 事前登记与结果留痕」。触发修订的是一条实测事实：完全合法的 <code>FILTER NOT EXISTS { ?p :milestone ?m }</code> 在 Ontop 5.1.0 上直接返回 <code>HTTP 500 · The expression Exists … is not supported yet</code>；而 Ontop 不提供 dry-run / EXPLAIN 接口，运行期无法预判一条 SPARQL 能否被重写。既然不可预判，就把可重写性判断前移到模板注册期，运行期只填槽位。原三闸门（含属性组 G1–G7、角色-模板 ACL、行级范围注入）的完整设计保留在 <code>docs/T2-闸门设计-可授权与可追责-v1.md</code>，本文按 v2 口径表述；被取代不等于被否定，行级范围仍是 t_project 补齐归属列后的首选方案。</div>

<h3>闸门口径：原设计 → 实测修订</h3>
<table>
<thead><tr><th style="width:12%">闸门</th><th style="width:30%">原设计（v1）</th><th style="width:36%">实测修订（v2）</th><th>触发依据</th></tr></thead>
<tbody>
<tr><td><b>① 可执行性</b></td><td>运行期 RDF4J 解析为 AST，校验语法并排除不可重写构造</td><td><b>前移到模板注册期</b>：模板谓词集 ⊆ 属性组声明、<code>scope_var</code> 必须存在、不可重写构造即拒注册；运行期仅槽位填充</td><td><code>FILTER NOT EXISTS</code> → 500；Ontop 无 EXPLAIN，运行期不可预判</td></tr>
<tr><td><b>② 可授权</b></td><td>IRI 白名单 + 角色-模板 ACL + 属性组纵深防御 + 行级范围 <code>VALUES</code> 注入</td><td><b>角色准入</b>（<code>role-A</code> / <code>role-B</code>）+ 模板谓词白名单；行级范围降为配置开关 <code>scope_mode</code>，<b>默认关闭</b></td><td><code>t_project</code> 无归属主体列，授权域为空；开关打开即 fail-closed（实测 403 <code>scope_empty</code>）</td></tr>
<tr><td><b>③ 可追责</b></td><td>约束注入与参数化（防注入），无独立留痕环节</td><td><b>事前登记 + 结果留痕</b>：<code>register</code> 先于判定、<code>result</code> 后写；哈希链 + 日锚定；应用账号无表级 INSERT，触发器禁 UPDATE/DELETE；参数化在槽位注入时完成</td><td>越权与伪造令牌同样落 register；root 改审计行被拒（1644）；20 行链校验 0 异常</td></tr>
</tbody>
</table>
<p style="font-size:11.5px;color:var(--muted);margin:6px 0 14px">补充一条实现口径：GraphDB 10.8 <b>内置 Ontop 5.1.0</b>，不需独立部署 Ontop 服务；原「四前置缺口」据此减为三个（R2RML 导出、<code>ql_class</code> 物化、MySQL 就绪）。原型映射采用 Ontop 原生 OBDA 语法（<code>graphdb/import/vkg.obda</code>，7 个 mapping），与 R2RML 等价，正式版可按 W3C 标准换 R2RML，重写结果一致。</p>

<h3>原型实测：映射（V0）与精确查询（V1）</h3>
<table>
<thead><tr><th style="width:20%">检查项</th><th>结果</th></tr></thead>
<tbody>
<tr><td><b>映射加载</b></td><td>7 个 mapping 全部通过（35 数据属性 + 4 对象属性）。<b>一处硬约束</b>：Ontop 5.1.0 的 <code>target</code> 只认<b>单行</b>，拆成多行报 <code>missing '.' at '&lt;EOF&gt;'</code>；与 OBDA 文档示例不符，映射模板须单行</td></tr>
<tr><td><b>实例与谓词覆盖</b></td><td><code>:Project</code> 49 个 = 表行数；项目侧 22 个谓词 = 21 数据属性 + <code>rdf:type</code>，无遗漏；35 个属性逐一执行 0 失败</td></tr>
<tr><td><b>类型与 IRI</b></td><td>金额 <code>xsd:decimal</code>、日期 <code>xsd:date</code>、文本 <code>xsd:string</code>；四个状态、<code>milestone</code>、<code>projectType</code> 输出为个体 IRI（如 <code>:state-sign-signed</code>）——证明「状态列存本地名」成立，模板 <code>:{state}</code> 直接拼 IRI，映射保持单表可重写、无需 IF/CASE</td></tr>
<tr><td><b>V1 精确查询</b></td><td>签约金额 &gt; 100 万命中 <b>2 项</b>（260385-6 3,803,325 / 220385-25067 3,768,000），条件下推为 SQL <code>WHERE sign_amount &gt; 1000000</code>，未拉全表</td></tr>
<tr><td><b>聚合一致性</b></td><td>按 <code>milestone</code> 分组：尾款 17 / 首付 17 / 验收 11 / 签约 1 / 未签约 3；合计 <b>20,486,700.00</b>，与源表签约总额 0 差额</td></tr>
<tr><td><b>可重写性边界</b></td><td><code>FILTER NOT EXISTS</code> → <b>HTTP 500</b>；改写 <code>OPTIONAL + FILTER(!BOUND(?m))</code> → 3 行（三行商机，均 <code>state-sign-unsigned</code>）。<code>VALUES</code> 多值、<code>COUNT/SUM/GROUP BY/ORDER BY</code>、数值比较、状态 IRI 过滤均正常。<b>影响面</b>：Agent 自由生成的否定条件、缺失条件查询会整条失效，必须改写</td></tr>
<tr><td><b>数据层防护</b></td><td><code>CHECK</code> 拒中文状态回填（4025）；复合外键拒跨项目的凭证挂接（1452）——v1 只建索引不建外键，脏数据会产出悬空 IRI 而不报错</td></tr>
</tbody>
</table>

<h3>闸门 PoC 实测：13 个用例全部通过</h3>
<table>
<thead><tr><th style="width:30%">用例</th><th>结果</th></tr></thead>
<tbody>
<tr><td><code>role-A</code> 查金额阈值</td><td>200，2 行</td></tr>
<tr><td><code>role-B</code> 查单项目详情</td><td>200，1 行，含跟踪文本与验收状态</td></tr>
<tr><td><code>role-cashier</code> 发起查询</td><td>403，<b>register 已留痕</b>（拒绝也先记账）</td></tr>
<tr><td>伪造 <code>token_jti</code></td><td>401，register 已留痕（role=unknown）</td></tr>
<tr><td>时序校验</td><td>register <code>seq=19</code> 早于 result <code>seq=20</code>，计划先于事实</td></tr>
<tr><td>业务只读账号写表</td><td><code>ERROR 1142</code>，无写权限</td></tr>
<tr><td>root 改/删审计行</td><td><code>ERROR 1644 AUDIT_APPEND_ONLY</code>，触发器拒绝</td></tr>
<tr><td>哈希链校验</td><td>20 行 0 异常；副本表改 1 行，<code>hash_ok=0</code> 且下一行 <code>link_ok=0</code>，断点可定位</td></tr>
<tr><td>审计员 / 出纳读留痕</td><td>审计员 200，出纳 403</td></tr>
<tr><td>范围开关</td><td>开 + 授权域空 → 403 <code>scope_empty</code>（fail-closed）；关 → 恢复</td></tr>
</tbody>
</table>

<h3>未闭合项（上线前必须处置）</h3>
<ul>
<li><b>归属列缺失</b>：<code>t_project</code> 无 <code>owner_id</code> / <code>owning_org</code>，<code>demand_dept</code> 是「来源-部门」复合枚举（14 值），不能当归属。行级范围只能靠授权表逐条映射，故开关保持关闭；要按组织自动展开，源系统须补归属字段。</li>
<li><b>暴露面</b>：GraphDB 7200 绑 <code>0.0.0.0</code>、免费版无用户体系，匿名请求直接返回 49 个实例，绕过全部闸门。必须网络隔离（绑 <code>127.0.0.1</code> 或内网白名单），否则闸门只是「有流程」不是「有控制」。</li>
<li><b>过期登记无清理</b>：<code>v_query_state</code> 能判 <code>expired</code>（TTL 300 秒），但缺定时任务；登记数 vs 执行数的对账需按日跑。</li>
<li><b>审计时间</b>：<code>created_at</code> 取容器 UTC（本地 14:40 写入为 06:40），需统一 <code>+08:00</code> 或显式存时区。</li>
<li><b>锚定可重算</b>：日锚定表可被高权限重算，生产需外送 WORM；<code>role-auditor</code> 未在 v4 ttl 落个体，A/B 与本体角色的对应写在 <code>t_query_role.onto_local</code>。</li>
</ul>'''

new_lines = lines[:i_h3] + NEW.split("\n") + lines[i_end + 1:]
h2 = "\n".join(new_lines)

# ---- 交叉引用同步 -------------------------------------------------------
reps = [
    # 架构图 TOOL 2 处理段（原文含行内 <b> 标签）
    ('三道闸门（RDF4J 解析 AST）：解析与可重写性 → IRI 白名单 → <b data-page-node-id="oHoz2JCwo9VipuTHSHZqbV">约束注入与参数化</b>；再交 Ontop 直查',
     '模板注册期准入（可重写性前移）→ 令牌解析与角色准入 → 事前登记 → 槽位注入 → 只读执行 → 结果留痕；交 Ontop 直查'),
    # 运行时展开批注
    ("T2 三闸门 + fail-closed　·　T3 三闸门 + 装配执行",
     "T2 模板准入 + 角色准入 + 事前登记　·　T3 三闸门 + 装配执行"),
    # 工具自描述表 T2 行
    ("三道闸门：解析与可重写性 → IRI 白名单 → 约束注入与参数化；任一不过 fail-closed",
     "按模板取数：注册期校验可重写性 → 角色准入（role-A / role-B）→ 事前登记 → 只读查询；任一不过 fail-closed"),
    # T1 确定性边界中对 T2 的引用
    ("仍须过 T2 的 IRI 白名单与 SHACL 校验",
     "仍须过 T2 的模板谓词白名单与 SHACL 校验"),
]
for old, new in reps:
    n = h2.count(old)
    assert n == 1, "锚点出现 %d 次: %s" % (n, old[:40])
    h2 = h2.replace(old, new)

io.open(P, "w", encoding="utf-8", newline="\n").write(h2)
print("已写入，长度 %d -> %d" % (len(h), len(h2)))
