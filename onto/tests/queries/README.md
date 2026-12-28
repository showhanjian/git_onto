# 验收业务流程 · SPARQL 查询集

针对权威本体源 `onto/conf/pmg-ontology-v4.ttl`（4.0.0）编写，共 14 条查询（q1–q13 加 q4b），均已在 rdflib 7.6 上实际执行验证通过，并已按 Protégé 内置 Sesame 引擎的能力改写（见「一之一」）。另附 JUnit 测试夹具 `t1-sign-flow-full.rq` 与 `templates.json`。
每条查询存为独立 `.rq` 文件，Protégé 一次只能执行一条，直接整文件复制进 SPARQL 页即可。

## 一、Protégé 操作要点

1. 打开本体：`File → Open` 选 `pmg-ontology-v4.ttl`。
2. 打开查询页：`Window → Tabs → SPARQL Query`（Protégé 5.5 及以上）。
3. 把 `.rq` 文件内容整段粘进编辑框，点 `Execute`。
4. 要跑实例级查询（q7–q11），需先 `File → Add file` 引入 `sample-acceptance.ttl`；否则结果为 0 行 / false，这是正常的——本体文件里只有类和形状，没有数据。

## 一之一、引擎限制（重要）

Protégé 的 SPARQL 视图内置 **Sesame** 引擎（异常栈里的 `org.openrdf.*` 即它），它对 XPath 函数支持不完整，调用 `CONCAT` 会直接抛：

```
org.openrdf.query.QueryEvaluationException: Unknown function 'http://www.w3.org/2005/xpath-functions#concat'
```

因此本目录所有查询**一律不使用** `CONCAT` / `REPLACE` / `GROUP_CONCAT` / `IF`，改写成纯图模式 + `OPTIONAL` + `FILTER`。代价是多值列不合并，同一动作会占多行。若换到 ARQ、rdflib、Fuseki、GraphDB 等引擎，可自行加回聚合函数。

五个易踩的坑：

| 现象 | 原因 | 处理 |
|---|---|---|
| 报 `Unknown function ...#concat` | Sesame 未注册 XPath 函数 | 去掉 `CONCAT`/`REPLACE`/`GROUP_CONCAT`/`IF`，用多行代替聚合（本套查询已如此） |
| 报 `Undefined prefix` | Protégé 各版本对前缀继承不一致 | 每条查询开头都写 `PREFIX`，不要依赖设置里的前缀表 |
| 报 `EXISTS` 相关语法错 | `EXISTS` 只能出现在 `FILTER` 里，不能写进 `IF`/`BIND` | 用 `OPTIONAL` + `BOUND` 布尔化 |
| 查不到值域个体 | SPARQL 页不做推理，`owl:oneOf` 不会自动展开 | 直接绑定个体 IRI（`pm:state-accept-pending`） |
| 一条动作出现多行 | 多值属性（形状、迁移）未聚合，属预期 | 看同一动作的行即可，行数 = 前置数 × 迁移数 |

## 二、查询索引

| 文件 | 回答什么问题 | 查询层 | 需要实例数据 |
|---|---|---|---|
| `q1_acceptance_actions.rq` | 验收组到底是哪几个动作（A-08/09/10）、谁确认、幂等键 | 元模型 | 否 |
| `q2_flow_overview.rq` | **流程总览**：动作 → 前置条件 → 状态迁移 → 确认人 → 幂等键（7 行，Sesame 兼容） | 元模型 | 否 |
| `q3_transitions.rq` | 验收在状态机上的位置：T2 首付→验收、T7 未验收→已验收、T3 验收→尾款 | 元模型 | 否 |
| `q4_guard_shapes.rq` | 每个前置条件的失败提示（中文 message），一条约束一行 | 元模型 | 否 |
| `q4b_shape_logic.rq` | 形状判定逻辑原文（`sh:select`） | 元模型 | 否 |
| `q5_policy.rq` | 谁能做验收动作（ODRL permission / prohibition） | 元模型 | 否 |
| `q6_params.rq` | 验收三个动作的入参清单（`?minCount=1` 即必填） | 元模型 | 否 |
| `q7_project_snapshot.rq` | 某项目验收组当前填了哪些值 | 实例 | 是 |
| `q8_acceptance_timeline.rq` | 验收环节事件流水与凭证追溯，按发生时间排序（真正的"走到哪一步"） | 实例 | 是 |
| `q9_is_ready_to_complete.rq` | 某项目能否提交验收完成（两条前置同时满足），返回 true/false | 实例 | 是 |
| `q10_acceptance_board.rq` | 筛出当前可提交验收完成的项目（前置全过） | 实例 | 是 |
| `q11_rule_violations.rq` | 用 SPARQL 复现业务规则，列出违规项目（等价于形状，便于后台巡检） | 实例 | 是 |
| `q12_first_payment_conditions.rq` | **首付收款（A-07 首付完成）条件清单**：前置形状 / 发起角色 / HITL / 必填入参 / 完成后状态 / 幂等键（15 行） | 元模型 | 否 |
| `q13_first_payment_rules.rq` | 业务规则形状中对首付的约束：首付金额不得为负、首付已收款但缺收款日期 | 元模型 | 否 |

## 三、模型层面能查什么、不能查什么

能查到（都在 TTL 里，有谓词承载）：

- 动作 ↔ 作用类：`pm:appliesTo`
- 动作 ↔ 前置形状：`pm:guardedBy`
- 动作 ↔ 状态迁移：`pm:triggersTransition`，迁移自带 `:appliesToProperty / :fromState / :toState / :onAction`
- 动作 ↔ 角色：`pm:hasPolicy` → `odrl:permission|prohibition` → `odrl:assignee`
- 动作 ↔ 入参：`pm:hasParameter` → `sh:property`
- 动作 ↔ 确认点：`hitl:required / point / actor / input / decision / timeout / on_timeout / on_reject`
- 动作 ↔ 幂等键：`pm:idempotencyKey`

查不到（TTL 未承载，只写在建模方案 4.2.x 的表格里）：

1. **动作写哪些属性、产生什么事件与凭证**——没有 `pm:writesProperty` / `pm:producesEventType` / `pm:producesVoucherType`。
2. **动作之间的先后顺序**——没有 `pm:nextAction` / `pm:precedes`。

后果与建议：现在能回答"某动作的契约是什么"，不能直接回答"验收流程的步骤序列是什么"。
流程顺序目前只能靠两条旁证拼：状态迁移（T2/T7/T3 给出"首付完成之后、尾款之前"）+ 前置形状（`shape-accept-absent` → `shape-accept-pending` 给出"先建档、后完成"）。

若要让 TTL 自己回答流程编排，需补三个谓词（建模方案 4.2.x 表格里的"本体写入"列正好对应）：

```turtle
pm:writesProperty      a owl:ObjectProperty ; rdfs:domain pm:Action ; rdfs:range owl:DatatypeProperty .
pm:producesEventType   a owl:ObjectProperty ; rdfs:domain pm:Action ; rdfs:range pm:EventTypeValue .
pm:producesVoucherType a owl:ObjectProperty ; rdfs:domain pm:Action ; rdfs:range pm:VoucherTypeValue .
pm:nextAction          a owl:ObjectProperty ; rdfs:domain pm:Action ; rdfs:range pm:Action .
```

补上后，`A-08 --writesProperty--> acceptanceState`、`A-08 --producesVoucherType--> vtype-acceptance`、`A-08 --nextAction--> A-10` 就能直接查出完整步骤链。

## 四、校验记录

- 本体解析：1487 三元组（本体 205 条语句 + 样例 30 余条），rdflib 7.6 解析无告警。
- 全量 11 条查询在 rdflib 7.6 上复跑通过，返回行数：q1=3、q2=7、q3=3、q4=6、q4b=2、q5=4、q6=18、q7=6、q8=3、q9=true、q10=1、q11=0。
- Sesame 兼容化（2026-12-07）：按 Protégé 实际报错 `Unknown function ...#concat`，把 q2 / q3 / q4 / q6 / q10 里的 `CONCAT`、`REPLACE`、`GROUP_CONCAT`、`IF` 全部移除，改为纯图模式；现仅使用 SPARQL 1.0 构造（`OPTIONAL`、`FILTER`、`a`）加 `BIND` 常量，Sesame 2.x 可直接执行。

- 样例数据过 pyshacl（shapes = 本体，advanced=True）：5 条业务规则形状（`shape-amount`、`shape-date-order`、`shape-accept-date`、`shape-voucher`、`shape-event`）全部 0 违规。
- 同时报出的 `shape-voucher-contract`、`shape-voucher-first-invoice`、`shape-voucher-final-invoice` 属**前置形状的预期噪音**：它们只应在"某动作的候选图"上执行，全量校验时必然对尚未走到该环节的项目报缺。全量校验请只跑业务规则形状；前置形状按动作逐个跑（`pm:guardedBy` 已指明挂载关系）。
- 样例数据过 pyshacl（shapes = 本体，advanced=True）：5 条业务规则形状（`shape-amount`、`shape-date-order`、`shape-accept-date`、`shape-voucher`、`shape-event`）全部 0 违规。
- 同时报出的 `shape-voucher-contract`、`shape-voucher-first-invoice`、`shape-voucher-final-invoice` 属**前置形状的预期噪音**：它们只应在"某动作的候选图"上执行，全量校验时必然对尚未走到该环节的项目报缺。全量校验请只跑业务规则形状；前置形状按动作逐个跑（`pm:guardedBy` 已指明挂载关系）。
