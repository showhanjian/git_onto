# 操作本体 MCP Server 原型（项目管理）技术设计（design）

> **文档状态说明（2026-12-20）**：本文是 **Phase-1 原型（Python + GraphDB）** 的设计文档，保留作历史依据。当前工程已迁移为 **Java 17 运行栈**（`onto/`，N1 命名统一 + N2 阿里云 MySQL 5.7）；现状源码级详细设计见 `../onto/docs/技术设计-业务本体平台详细设计.html`。

> 对应 `docs/proposal.md`。本期为**原型**：主干能力（一份本体 → 一个 MCP Server → 三个能力引擎 → 一条业务闭环）必须真实可跑；判定规则必须只来自本体；其余按 proposal 第 10 节简化。

## 1. 技术选型及理由

| 项 | 选择 | 为什么 | 为什么不选其他 |
|---|---|---|---|
| 语义定义库 | GraphDB 10.8（RDF 库 + SPARQL 端点） | 项目已导入 v4 ttl（含物化与相似度索引），是唯一事实源；裸 SPARQL 端点可直接做判据读取 | 不用 Jena/Fuseki：现有资产、索引与实测基线都在 GraphDB；不用关系库存定义：失去 OWL 推理与 SPARQL 统一读写 |
| 实例虚拟化 | GraphDB 内置 Ontop（虚拟仓库 `pmg-vkg`） | SPARQL 由 Ontop 重写为 SQL 直查 MySQL，数据零搬运；一个端点同时是「查询入口 + 判据来源」 | 不独立部署 Ontop 服务：10.8 已内置，少一个进程与一份配置；不物化实例到 RDF：会引入同步问题 |
| 交互协议 | MCP over stdio，JSON-RPC 2.0，协议版本 2024-11-05 | 宿主 Agent 侧零适配即可发现与调用；stdio 不需要端口与鉴权，原型最省 | 不用 MCP HTTP/SSE：本期无推送需求（proposal N2）；不引入 MCP SDK：仅需 5 个方法，手写约 200 行，避免依赖 |
| 服务语言 | Python 3 + 标准库（`http.server`、`urllib`、`json`） | 与既有 T1 探针、T2 PoC、T3 实现同栈，可复用；无第三方依赖，环境干净 | 不用 FastAPI/Flask：多一层依赖与启动方式，原型无收益 |
| 关系库 | MariaDB（容器 `pmg-mysql`） | 留痕（动作日志、登记与结果事件）、外部事实、角色表已在此；外部四服务 mock 共库 | 不引入第二套存储：留痕与外部回执需要同库事务性对照 |
| 外部能力 | 四服务 mock（单进程多端口） | 真系统未接；mock 提供幂等键、CAS、回执双词表，形态与真接口一致 | 不直连真系统：proposal N6 |
| 测试 | 独立断言脚本（无 pytest 依赖） | 现有 112 项即此形态，可直接沿用 | 不迁移测试框架：迁移成本＞收益，且需重写断言 |

## 2. 总体架构

```
┌──────────────────────────── 宿主 Agent（MCP 客户端）────────────────────────────┐
│  读资源取发现模板 → 6 个工具：取语义 → 规划 → 取数 / 执行 → 渲染卡片 → 回填/取消 │
└───────────────────────────────────┬──────────────────────────────────────────────┘
                             MCP · stdio · JSON-RPC 2.0
┌───────────────────────────────────┴──────────────────────────────────────────────┐
│  统一 MCP Server（单进程，零判定）                                                │
│  T1: pmg_context │ T2: pmg_instances │ T3: pmg_act/pmg_card_*  ×5               │
│  资源: pmg://queries/actions │ pmg://queries/action-fields  （发现模板）         │
└───────┬───────────────────┬────────────────────────────────┬─────────────────────┘
        │ HTTP              │ HTTP                           │ HTTP
┌───────┴───────┐   ┌───────┴────────┐              ┌────────┴─────────┐
│ T1 服务 :7301 │   │ T2 服务 :7302  │              │ T3 受控行动 :7303│
│ 语义供给      │   │ 实例查询       │              │ 受控行动（现状） │
│ 只读·无闸门   │   │ 登记+角色准入  │              │ 三闸门+卡片      │
└───────┬───────┘   └───────┬────────┘              └────────┬─────────┘
        │ SPARQL            │ SPARQL(Ontop)                  │ HTTP
┌───────┴───────────────────┴────────────┐        ┌──────────┴────────────┐
│ GraphDB 7200                            │        │ 外部四服务 7311-7314  │
│  pmg-def（定义库）  pmg-vkg（虚拟实例）  │        │ 签约/首付/验收/尾款   │
└─────────────────┬───────────────────────┘        └──────────┬────────────┘
                  │ Ontop 重写 SQL                            │ 同库
┌─────────────────┴──────────────────────────────────────────┴────────────┐
│ MariaDB：业务表（只读）+ 留痕表（t_action_log / 登记与结果事件）+ 外部事实 │
└──────────────────────────────────────────────────────────────────────────┘
```

三条不变量（原型也必须成立）：

1. **一个事实源**：GraphDB 是唯一判据来源；服务进程内不保存任何规则副本。
2. **判定不下沉**：MCP 层只转发；判定只在 T2（准入 + 登记）与 T3（三闸门）。
3. **本体不落业务数据**：本库只存回执副本与留痕，写由外部执行。

## 3. 模块划分与职责

| 模块 | 位置 | 职责 | 明确不做 | 依赖 |
|---|---|---|---|---|
| MCP 工具层 | `graphdb/mcp_server.py`（由 `t3/mcp_server.py` 升为统一入口） | 握手、列工具、调工具；HTTP 转发；错误映射 | 不做任何判定、不做参数默认值填充、不缓存结果 | T1/T2/T3 三个服务 |
| T1 语义服务 | `graphdb/t1/t1_service.py`（新增） | 接收单条 SPARQL → 执行 → 返回 bindings；空结果与错误分类 | 不拼 SPARQL、不做多跳循环、不做意图解析 | GraphDB `pmg-def` |
| T2 实例服务 | `graphdb/t2/t2_service.py`（由 PoC 收编） | 令牌索引解析角色 → G1 角色准入 → G2 语句安全闸门 → 执行 → 审计跟踪 | 不做模板化、不做行级范围注入、不返回登记外的元数据 | GraphDB `pmg-vkg`、MariaDB |
| T3 受控行动 | `graphdb/t3/api.py`（现状沿用） | 三闸门 + 卡片 + 装配段 + 转发 + 留痕 | 不重做身份、不做推送 | 四外部服务、MariaDB、GraphDB |
| 本体规格装载 | `graphdb/t3/spec.py` | 每请求实时读定义库（合并单条 UNION），生成动作 / 参数族 / 形状 / 真值表；实例库谓词就绪用单条 VALUES 批量探测 | 不缓存到磁盘；判据随本体即时生效 | GraphDB |
| 闸门纯函数 | `graphdb/t3/gate.py` | 授权、参数、前置三类判定 | 不含 IO、不含日志 | — |
| 外部 mock | `graphdb/t3/ext_services.py` | 四阶段十二端点、幂等、CAS | 不做治理 | MariaDB |
| 演示脚本 | `graphdb/demo/demo_all.py`（新增） | 一条命令跑四阶段并打印证据 | 不做断言替代测试 | MCP 或 HTTP |
| 回归 | `graphdb/t3/tests/test_*.py`、`graphdb/test_mcp_unified.py`、`graphdb/t2/run_cases.py` | 既有用例（6 个 T3 测试集中在 `t3/tests/`） | — | — |

## 4. 端到端数据流

**认知路径（读语义）**

1. 宿主读资源目录（resources/list + resources/read）→ 取回两个发现模板（`pmg://queries/actions`、`pmg://queries/action-fields`）；工具目录 tools/list 为 6 个工具。
2. 宿主把模板原文作为单条 SPARQL 调 T1 → T1 直接转发 GraphDB `pmg-def` → 返回语义化列名的 bindings（动作清单 / 字段规格），与 T3 闸门同源。
3. 宿主在自身侧按约定装配事实 / 事理 / 行动三层语义包；服务端不参与装配。
4. 宿主据此规划：需要数据→T2；需要写入→T3。

**治理路径（取数与执行）**

5. T2：宿主调 T2 → 服务按操作者标识取角色 → G1 角色准入判定 → G2 语句安全闸门（只读 / 补上限）→ 执行（Ontop 重写 SQL）→ 审计跟踪（写 result 事件）→ 返回结果与登记号。
6. T3：宿主调动作 → 授权裁定（含义务）→ 参数校验（缺失/需确认则出卡）→ 卡片回填后重跑参数与前置 → 前置形状（读当前值经 Ontop 代入）→ 装配段（幂等键、路由绑定）→ 转发外部 → 校验回执 → 留痕 → 返回回执。

**卡片子流程**

7. 出卡：写 `card_issue`（含补入前字段快照）→ 返回卡片视图（标题、字段、缺失项、剩余时间、可用操作）。
8. 回填：校验归属与状态 → 合并 → 重跑参数与前置 → 通过则写 `card_consumed`（唯一约束抢占）→ 转发。
9. 取消：仅归属人；写 `card_cancelled`；不写业务、不调外部；重复取消幂等。
10. 恢复：按操作者 + 状态查开放卡（由事件推导，不落状态列）。

## 5. 核心数据结构

| 名称 | 形态 | 关键字段 | 说明 |
|---|---|---|---|
| 工具描述 | JSON（进程内常量 + 运行时补充） | name / description / inputSchema | 描述由本体标签与参数族生成，避免两处维护 |
| 动作目录项 | JSON | actionId / title / permission / prohibition / duty / params / hitlRequired / fields[] | 一个动作一条，字段规格同时供校验器与卡片 |
| 字段规格 | JSON | name / label / type / required / enum / value / order | type 由本体 datatype 映射，枚举去掉个体前缀 |
| T1 结果 | SPARQL JSON bindings | 变量 → {type, value} | 不加工、不改名；空集合法 |
| T2 请求 | JSON | sparql / operatorId / tokenJti | 角色不由请求体声明 |
| T2 结果 | JSON | regNo / rows / rowCount / elapsedMs | 不返回结果数据以外的登记细节 |
| 动作请求 | JSON | operator{id, tokenJti} / params{projectId（内部序号）, projectName, projectCode?, stage, amount, date, voucherId,...} | 角色由令牌解析，请求体 roles 不认（见第 9 节）；`projectId` 只认内部序号或实例 IRI |
| 卡片视图 | JSON | cardId / actionId / title / state / mode / fields[] / missing[] / present / ttlRemaining / actions[] | submit / cancel 两个可用操作 |
| 执行回执 | JSON | receiptId / state / ontoState / idempotencyKey / raw | state 为外部词表，ontoState 为本体词表 |
| 动作日志 | 表 append-only | log_id / ts / trace_id / card_id / actor / action_id / project_id（可空） / event_type / outcome / payload / payload_sha / prev_sha | 卡片四态全部由事件推导，无状态列；A-01 建档前为 NULL |
| 外部事实 | 表 | (domain, project_id) 主键 / project_code（可空快照） / state / onto_state / amount / biz_date / doc_no / bank_ref / conclusion / ver / idem_key / receipt_no | 回执副本，非业务主数据；按内部序号关联 |

**项目身份模型（2026-12-15 起）**

- `t_project.id`（`BIGINT UNSIGNED AUTO_INCREMENT`）为唯一内部序号：主键 / 唯一索引；本体对应 `pm:serialId`（`xsd:integer`，`skos:notation "t_project.id"`）；实例 IRI 为 `http://example.org/pmg#project/{id}`。
- `t_project.project_code` 为业务编号：字符集保持编号类 ASCII `^[A-Za-z0-9_.\-]{1,64}$`，**可空**；非空唯一（`uk_project_code` + 形状 `shape-code-unique`）；A-01 签约登记 / A-02 变更可空；**A-04 签约完成必填**（`required_extra["A-04"]=["projectCode"]`，缺则出卡补录）；签约完成后仍缺失违反形状 `shape-sign-code-required`。
- `t_project.project_name` 必填，支持中文（utf8mb4），本体 `pm:projectName` 直接映射。
- 所有入参 `projectId` 只认内部序号（纯数字，或完整 IRI 取尾段），不兼容旧业务编号；关联表 `t_event.project_id`、`t_voucher.project_id`、`t_ext_fact(domain, project_id)`、`t_action_log.project_id` 一律按内部序号关联，编号仅作可空快照。
- A-01 签约登记使用独立参数族 `pm:params-sign-register`（去 `projectId`，必填 `projectName` + `stage`）：首次受理参数通过即建档 `INSERT t_project` 取自增 id；弃卡留草稿行，靠 `sign_state IS NULL` 过滤；卡片提交时若尚无序号再建档。
- 迁移脚本：`graphdb/sql/04-project-identity.sql`（备份 `graphdb/mysql-backup/pmg-before-identity-20261215.sql`）；全量 DDL 见 `graphdb/sql/01-schema.sql`。

事件类型：`card_issue`、`card_consumed`、`card_cancelled`、`gate_reject`、`forward_ok`、`auth_code_issue`、`registry_register`、`registry_result`。

## 6. 关键接口设计

### 6.1 MCP 工具（6 个：HITL 读合并 + 写分离）

| 工具 | 入参 | 转发 | 成功返回 | 失败返回 |
|---|---|---|---|---|
| `pmg_context`（新） | `sparql`（单条 SELECT） | `POST :7301/context` | `{bindings, rowCount, elapsedMs}` | 400 非单条只读查询 / 504 超时 |
| `pmg_instances`（新） | `sparql`、`operatorId`、`tokenJti?` | `POST :7302/instances` | `{regNo, rows, rowCount}` | 401 / 403 / 400 / 502 |
| `pmg_act` | `actionId`、`operatorId`、`tokenJti`、`params` | `POST /actions/{id}` | 回执 或 卡片 | 403 / 400 / 409 |
| `pmg_cards`（只读） | `op`、`operatorId?`/`cardId?`、`limit?` | `op=list`→`GET /cards?state=open`；`op=view`→`GET /cards/{id}` | 卡片列表 / 单卡视图 | isError / 404；条件必填缺失 → -32602 |
| `pmg_card_submit` | `actionId`、`cardId`、`operatorId`、`tokenJti`、`fields` | `POST /actions/{id}/card` | 回执 | 400 / 409 |
| `pmg_card_cancel` | `actionId`、`cardId`、`operatorId`、`tokenJti`、`reason?` | `POST /actions/{id}/card/cancel` | `{status:"cancelled"}` | 409 |

**发现资源（2 个，经 resources/list + resources/read 取回模板原文，由 pmg_context 执行）**

| 资源 URI | 内容 | 用途 |
|---|---|---|
| `pmg://queries/actions` | `queries/actions.rq` | 规划阶段：动作编号 / 中文名 / 角色 / 参数族 / 闸门 / HITL |
| `pmg://queries/action-fields` | `queries/action-fields.rq` | 调用阶段：某动作参数族的字段规格（替换模板中 A-05） |

能力发现原由 `pmg_actions` 独立工具承担，现收敛为「资源模板 + `pmg_context` 执行」：二者共读 `pmg-def` 定义库，与 T3 闸门同源；`GET /actions` 端点保留为 T3 内部调试用，不再对 Agent 暴露。

MCP 方法：`initialize`、`notifications/initialized`、`tools/list`、`tools/call`、`resources/list`、`resources/read`、`ping`。其中 `initialize` / `notifications/initialized` / `ping` 为协议握手与保活所必需，**不构成对宿主的功能承诺**（6 个工具 + 2 个发现资源才是）。错误映射：HTTP 4xx/5xx → `isError: true` 且正文保留 `code`；协议层异常 → JSON-RPC error（-32602 参数非法 / -32601 未知工具/未知资源）。

### 6.2 服务端 HTTP

| 服务 | 端点 | 说明 |
|---|---|---|
| T1 :7301 | `GET /health`、`POST /context` | 无状态；只接受单条 SELECT，其它 400；`/health` 返回服务名 / 定义库版本 / 可达性，版本无 manifest 时取 `owl:versionInfo` 并标注来源 |
| T2 :7302 | `GET /health`、`POST /instances` | 先登记后判定；判定拒绝同样留痕 |
| T3 :7303 | 现有 9 个端点 | 目录 / 动作 / 卡片三件套 / 单卡 / 取消 / 健康 / 按卡回查日志 / 授权码 |

依赖地址一律由环境变量覆盖（`PMG_GRAPHDB_DEF`、`PMG_GRAPHDB_VKG`、`PMG_MYSQL_CONTAINER`、`PMG_T1_URL`、`PMG_T2_URL`、`PMG_T3_URL`），默认值指向本地实例；这样才能构造「不可达」「地址错误」类用例，且换环境不改代码。

### 6.3 错误码

| 码 | 状态 | 含义 | 产生层 |
|---|---|---|---|
| `policy_denied` / `prohibition` | 403 | 角色无许可 / 被禁止 | T3 授权 |
| `param_invalid` | 400 | 类型、取值或交叉字段不合法（含 `projectId` 非内部序号、`projectCode` 违反 ASCII 编号约束） | T3 参数 |
| `project_code_duplicate` | 400 | 项目编号已存在（建档唯一键 1062） | T3 建档 |
| `param_missing` | 200 + 卡片 | 必填缺失，出补入卡 | T3 参数 |
| `guard_unmet` | 409 | 前置形状不通过（带实际值） | T3 前置 |
| `card_consumed` / `card_expired` / `card_mismatch` / `card_cancelled` | 409 | 卡片不可用 | T3 卡片 |
| `action_not_found` | 404 | 动作标识不存在（新增） | T3 路由 |
| `version_conflict` | 409 | 外部 CAS 失败 | 透传外部 |
| `receipt_mismatch` | 502 | 回执状态与本体内在状态与迁移不一致 | T3 装配 |
| `query_not_select` / `query_not_single` / `query_empty` | 400 | 非只读 / 非单条 / 空语句 | T1、T2 |
| `query_invalid` | 400 | 通过本地校验但定义库判语法或语义错（`upstreamStatus` 保留上游状态码） | T1、T2 |
| `unauthorized` | 401 | 令牌缺失 / 无效 / 已停用（身份只由令牌解析） | T1 无、T2/T3 |
| `no_permission` | 403 | 角色不在许可集：T2 取本体 A-14 permission，T3 取动作 ODRL permission | T2、T3 |
| `audit_unavailable` | 503 | 审计跟踪写不进（fail-closed，不返数据） | T2 |
| `rewrite_unavailable` | 502 | 外部不可下推或执行失败 | T2、T3 |
| `timeout` | 504 | 依赖超时 | 各服务 |
| `dependency_unavailable` | 503 | 依赖不可达 | 各服务 |

## 7. 状态流转

**卡片（四态，全部由事件推导）**

```
           card_issue
   (none) ───────────► open
                        │  card_consumed  ──► consumed（唯一约束抢占，二次 409）
                        │  card_cancelled ──► cancelled（仅归属人；重复取消幂等）
                        └  过期惰性判定   ──► expired（不写事件、不起定时器）
```

**动作执行**：`收到 → 授权 → 参数 → 前置 → 装配 → 转发 → 回执校验 → 留痕`。任一闸门失败即终止，且终态必写一条事件（拒绝也留痕）。

**T2 请求**：`收到 → G1 角色准入 → G2 语句安全闸门 → 执行 → 审计跟踪(result)`。拒绝请求同样写 result 行（decision=deny）。

**外部阶段**（四服务同构）：`expecting → received`，完成态与作废态以外部回执状态词表为准；本库只存回执副本（`state` + `ontoState`），不与外部争权威，也不自行推断终态。

## 8. 错误处理

| 分类 | 处理 | 是否可重试 |
|---|---|---|
| 输入不合法（400） | 直接返回，附字段与期望 | 修参后可重试 |
| 判定拒绝（403/409） | 返回原因与实际值；留痕 | 不可原样重试 |
| 卡片不可用（409） | 返回具体状态；提示重新发起 | 换新卡重试 |
| 依赖超时（504） | 返回超时目标；不返回部分结果 | 可重试，需幂等键 |
| 外部已受理但回执不符 | 判定失败、保留回执 | 人工核对，不自动重试 |
| 依赖不可达（503） | 明确不可达目标 | 依赖恢复后重试 |
| 协议层错误 | JSON-RPC error，不吞异常 | 修正调用 |

原则：**拒绝不是异常**——拒绝走结构化返回并留痕；只有「结果未知」才需要人工介入，且必须保留可对账的痕迹。

## 9. 权限、安全与隐私

- **判定集中**：授权只在 T3（本体 ODRL，含义务与授权码）、准入只在 T2（角色表）；MCP 层零判定。
- **身份口径（T2/T3 统一）**：角色只由 `tokenJti` 经 `graphdb/common/identity.py` 查 `pmg_gov.t_user_token` 解析，请求体里的 `roles` 一律忽略；主体取令牌里的 `userId`，不信请求自称。令牌缺失/无效/停用 → 401 `unauthorized`；角色不在许可集 → 403 `no_permission`。**角色名与本体一致**（`role-A` / `role-B` / `role-C` / `role-system`），权限判据仍只在两处：T3 的动作 ODRL、T2 的 A-14 permission。角色表 `t_query_role` 已降级为历史对照，不再作授权权威。
- **最小暴露**：GraphDB 7200 只绑本机/内网；MCP 用 stdio 不开端口；T1/T2/T3 均绑 `127.0.0.1`。
- **不落敏感数据**：留痕只存字段名、补入前后值与摘要，不存整包业务报文；结果集不写库。
- **追责可回放**：任一请求可由 `traceId`、任一卡片可由 `cardId` 回查完整事件序列。
- **红线**：外网可达即视为配置错误；账号分离（只读/应用/审计）不得合并。

## 10. 性能考虑与降级方案

| 关注点 | 原型预期 | 降级 |
|---|---|---|
| T1 查询 | 定义库规模小（千级三元组），单次 < 1s | 超时 30s 返回 504，不降级为部分结果 |
| T2 查询 | 49 项目量级，直查毫秒级 | 未写上限自动补 200；不可下推构造归 502 |
| T3 动作 | 单次外部调用毫秒级；一次判定约 3–6 次库读 | 外部超时 10s；库读超时 5s |
| 并发 | 单宿主演示，串行足够 | 卡片一次性靠唯一约束，不依赖锁 |
| 启动 | 规格装载 + 三服务 + 四 mock，秒级 | 依赖未就绪即启动失败并指明目标；定义库版本与运行库不一致只告警并标注，不阻断（proposal N4） |

## 11. 目录结构

```
graphdb/
├── mcp_server.py            # 统一 MCP 服务（7 工具 + 2 发现资源，零判定）  ※由 t3/mcp_server.py 升位
├── demo/
│   └── demo_all.py          # 四阶段一条命令演示
├── t1/
│   ├── t1_service.py        # 语义供给服务 :7301
│   └── test_t1_service.py   # 契约用例
├── t2/
│   ├── t2_service.py        # 实例查询服务 :7302（PoC 收编）
│   ├── t2_gate.py           # 现有 PoC（保留作对照）
│   ├── templates.json
│   └── run_cases.py         # 15 项用例
├── t3/
│   ├── api.py  gate.py  spec.py  binding.json  demo_t3.py
│   ├── ext_services.py      # 外部四服务 :7311-7314
│   ├── sql/                 # 外部事实表、动作日志表
│   └── tests/               # 6 个测试（test_ext_services + test_t3_L1..L5）
├── queries/*.rq             # T1 参考查询 + 2 个发现模板（actions.rq / action-fields.rq）
├── import/vkg.obda          # Ontop 映射
└── data*/                   # 运行数据（不入库）
```

## 12. 需求-方案对应关系

| proposal 需求 | 设计落点 | 验收 |
|---|---|---|
| F1 统一工具面 | §2、§3 MCP 工具层、§6.1 | A1 |
| F2 T1 语义供给 | §3 T1 服务、§6.2 | A2、A10 |
| F3 T2 实例查询 | §3 T2 服务、§7 T2 请求 | A8、A10 |
| F4 T3 受控行动 | §3 T3 受控行动、§6.3、§7 动作执行 | A3、A6、A7 |
| F5 卡片闭环 | §5 卡片视图、§7 卡片四态、§6.1 | A4、A5 |
| F6 外部统一调用 | §2 外部四服务、§7 外部阶段 | A3 |
| F7 一条链演示 | §11 demo_all.py | A3 |
| F8 回归基线 | §3 回归、§11 | A9 |
| N1 ~~不做令牌~~（已实现） | §9 身份口径：统一令牌解析，角色名对齐本体 | — |
| N2 不做推送 | §7 卡片四态（纯拉取） | — |
| N3 路由仍走配置 | §3 T3 受控行动 | A10 |
| N4 无启动一致性校验 | §10 启动 | — |
| N5 无哈希链 | §5 动作日志 | — |
| N6 外部 mock | §3 外部 mock | — |
| N7 单本体 | §2 事实源 | — |
| N8 无界面 | §6.1 | — |
| N9 不做性能优化 | §10 | — |
| N10 无行级范围 | §9 判定集中 | — |
| N11 不做 A-14 | §3 T3 受控行动（仅 13 动作） | A-15～A-17 已从本体移除 |
| N12 无分页游标 | §6.1 `pmg_cards`（op=list） | — |
| N13 描述无三段语义 | §5 工具描述（label + 参数族） | — |
| N14 不实现对账补偿 | §7 动作执行 | — |
| N15 无会话持久化 | §7 卡片四态 | — |
| N16 不做同义词扩展 | §3 T1 服务（空集合法） | — |
