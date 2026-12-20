---
name: pmg-ontology-guide
description: 本技能用于操作 Onto 本体 MCP 工具时的稳定方法：当用户要求推进或查看项目生命周期动作（签约登记、首付、验收、尾款等），或查询本体定义、项目实例、审批卡片时使用。规定「读动作模板 → 查定义上下文 → 查实例事实 → 执行动作 → 处理卡片 → 汇报」的必经顺序与拒绝恢复规则。触发词：推进项目、签约登记、首付、验收、尾款、项目状态、动作定义、前置条件、审批卡片、授权码、本体查询。
agent_created: true
---

# Onto 本体操作指南

## 定位

本技能为宿主 Agent 提供操作 Onto 本体 MCP 工具（Java 版 `onto-tools 2.0.0`，stdio）的稳定方法，使“能力发现、上下文读取、按需执行”按固定顺序完成。

本技能**只承载方法**。动作清单、参数族、字段枚举、状态词表、角色与前置形状都会随本体变化，必须实时从 MCP 资源模板、`onto_context`、`onto_instances` 读取，不得从记忆或本技能中照抄。

## 工具与资源（6 工具 + 2 资源）

- 资源（模板原文，`resources/read` 读取，`application/sparql-query`）：
  - `onto://queries/actions`：动作清单模板（编号/中文名/允许与禁止角色/参数族/前置形状/HITL）。
  - `onto://queries/action-fields`：字段规格模板；把 FILTER 中 `A-05` 替换为目标动作编号后执行。
- 工具：
  - `onto_context`：查定义库（本体自身），必填 `sparql`，返回 `bindings`、`rowCount`、`elapsedMs`。
  - `onto_instances`：查实例库，必填 `sparql`、`operatorId`、`tokenJti`，返回 `rows`、`rowCount`、`regNo`。
  - `onto_actions`：发起动作，必填 `actionId`、`operatorId`、`tokenJti`、`params`。
  - `onto_card_view`：只读查卡片，`op=list|view`。
  - `onto_card_submit`：提交/确认卡片。
  - `onto_card_cancel`：取消卡片。

## 不可违背的规则

1. `operatorId` 与 `tokenJti` 只能取自当前会话；不得编造、借用他人身份或自报角色。缺失时先向用户确认，再调用任何工具。
2. 每次会话先发现动作（读 `onto://queries/actions` 并以 `onto_context` 执行），再调 `onto_actions`；不凭历史目录记忆直接动作，不调用已废弃的旧 8 工具接口（旧 Python 原型 `graphdb/mcp_server.py`）。
3. 不编造动作编号、参数名、项目标识或本体 IRI，一律通过工具解析。
4. `projectId` 是项目的内部序号（纯数字）或实例 IRI 尾段，不是业务编号 `projectCode`。
5. 所有写入只走 `onto_actions` 或 `onto_card_submit`。`need_input` 不是失败，不得把卡片当失败结果；不得代替用户填写或确认卡片。
6. 工具结果 `isError: true` 表示业务拒绝，不是传输故障：按 `code`、`missing`、`invalid`、`failures` 定位原因并修正，最多重试一次，禁止原样重复失败调用。
7. SPARQL 必须是单条只读 `SELECT`；前缀与已验证模板见 `references/query-templates.md`。

## 工作流程

**第 1 步 · 发现动作。** `resources/read(uri="onto://queries/actions")` 取动作清单模板原文，把它作为 `sparql` 调 `onto_context`，读取动作编号、中文名、许可/禁止角色、参数族、前置形状与 HITL 要求。需要字段规格时，`resources/read(uri="onto://queries/action-fields")` 取模板，将 FILTER 中的 `A-05` 替换为目标动作编号，再以 `onto_context` 执行。

**第 2 步 · 读取定义上下文。** 调用 `onto_context`，只传单条只读 SPARQL `SELECT`。把返回的 `bindings` 当作流程语义的唯一来源：哪些角色可执行、有哪些前置条件、某参数族要求哪些字段。

**第 3 步 · 读取实例事实。** 调用 `onto_instances`，带 `operatorId`、`tokenJti` 与单条只读 SPARQL `SELECT`。返回 `rows` 与审计登记号 `regNo`；按 `pm:serialId` 找到目标项目并查看当前状态，再判断动作是否适用。

**第 4 步 · 执行动作。** 调用 `onto_actions`，按字段规格组装 `actionId`、身份与 `params`。按返回的 `status` 解读：

- `applied`：执行完成。汇报回执号、外部状态、本体状态与幂等键。
- `need_input`：已签发卡片。向用户渲染卡片：标题、`mode`、`missing`、`present`、字段规格、`ttlRemaining` 以及提交/取消选项；收集用户输入后，仅把用户提供的字段交给 `onto_card_submit`。
- `rejected`：查下方拒绝处置表并修正。

**第 5 步 · 卡片循环与恢复。**

- `mode=fill`：向用户询问 `missing` 字段，补齐后以 `{actionId, cardId, operatorId, tokenJti, fields}` 调 `onto_card_submit`。
- `mode=confirm`：展示 `confirm.params` 并请用户明确确认；得到确认后才提交 `fields: {"_confirm": true}`。
- `card_expired` 时重调 `onto_actions` 签发新卡；遇到 `card_consumed`、`card_cancelled`、`card_not_found`、`card_mismatch` 时用只读工具 `onto_card_view` 的 `op=view` 查状态；宿主重启或换端后用 `onto_card_view` 的 `op=list` 恢复待办。
- 仅在用户要求时通过 `onto_card_cancel` 取消卡片。

**第 6 步 · 汇报。** 用中文汇报：动作、项目内部序号（有业务编号时一并给出）、权威状态、回执号、可回查的 traceId/cardId/regNo。被拒时说明具体违反的规则与可行的修正方式，不把推测当结论。

## 拒绝处置

| 信号 | 含义 | 下一步 |
|---|---|---|
| `param_invalid` 且带 `invalid[]` | 字段名称/格式/范围或交叉规则不合法 | 按字段规格修正所列字段；字段值属于用户时向用户索取 |
| `param_missing`（非预期出现） | 执行前缺少必填字段 | 对照动作清单与字段规格核对；补齐或发起卡片 |
| `guard_unmet` 且带 `failures[]` | 前置形状未满足 | 读失败形状项，用 `onto_instances` 核对实例状态，说明缺少哪项前置 |
| `prohibition`（403） | 当前角色无权限 | 告知所需角色，不得切换身份重试 |
| `project_code_duplicate` | 业务编号已被占用 | 请用户换一个编号；该字段可空时也可不填 |
| `card_incomplete` 且带 `missing[]` | 卡片提交后仍缺必填字段 | 请用户补齐缺失字段 |
| `confirm_required` | 确认卡未带 `_confirm=true` | 先取得用户明确确认 |
| `card_expired` | 卡片已过期 | 重调 `onto_actions` 签发新卡 |
| `card_consumed` / `card_cancelled` / `card_not_found` / `card_mismatch` | 卡片已关闭或与动作不匹配 | 用 `onto_card_view`（`op=view`）查看；必要时重新发起动作 |
| `no_permission`（实例查询 403） | 角色无权查询实例 | 汇报拒绝结果与登记号 |
| `query_invalid` / `query_empty` / `query_not_select` / `query_not_single` | SPARQL 违反只读单条 SELECT 约束 | 参照 `references/query-templates.md` 重写 |
| `service_unreachable` / `dependency_unavailable` / `audit_rejected` / `timeout` | 后端或审计不可用 | 停止并汇报环境问题，不循环重试 |

## 反模式

- 凭记忆列出动作或状态，而不读 `onto://queries/actions` 并通过 `onto_context` 获取。
- 调用不存在的旧工具名，或旧 Python MCP 入口。
- 用 `projectCode` 查到项目后，把编号当作 `projectId` 传入。
- 让用户编辑从未渲染过的卡片，或自动提交 `_confirm`。
- 输入未变就重复同一被拒调用。
- 把 `need_input` 当作失败或放弃任务的理由。

## 验证

在仓库根目录运行只读冒烟（经真实 MCP stdio，走 `initialize → tools/list → resources/list → resources/read → onto_context → onto_instances`；不调 `onto_actions`、不写业务数据，仅产生一条实例查询审计记录）：

```bash
python .workbuddy/skills/pmg-ontology-guide/scripts/smoke.py
```

前置：T1 :7301、T2 :7302、T3 :7303 已启动（`onto/scripts/healthcheck.ps1` 7/7 UP），`onto/app/onto-mcp.jar` 存在；身份默认 `fzr01` / `jti-fzr01-test`，可用环境变量 `ONTO_OPERATOR` / `ONTO_TOKEN_JTI` 覆盖。
