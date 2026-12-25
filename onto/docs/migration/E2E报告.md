# T4-4 E2E 与 MCP 宿主联调报告

- 任务：T4-4 E2E 与 MCP 宿主联调　P0
- 执行时间：2026-12-20（凌晨）
- 被测对象：全 Java 新栈（context-discover :7301、instances-query :7302、action-control :7303、ext-services :7311–7314、Fuseki :3030/onto-def、Ontop :8080/sparql、MariaDB 容器 `pmg-mysql`/单库 `onto`）
- 宿主实现：`onto/platform/tests/src/test/java/org/onto/tests/E2eTest.java`（8 个有序 `@Test`）
- 结论：**通过**。全链（商机建档→签约→首付→验收→尾款）8 次写动作均按预期状态码与权威回执推进；宿主侧经 `java -jar onto/app/mcp-server.jar` 走 stdio，6 工具 2 资源与金标准 `svc-mcp-handshake.json` 逐字段一致且 mcp-server 未改动；E2E 8/8、全工程 116/116 通过，差分回归结论不变（FAIL=0 / 12/12 OK）。

---

> **口径变更（2026-12-23，回写改造后）**：外部四服务（contract / first / acceptance / final）已按本体写入声明（`pm:writesProperty` / `pm:producesEventType` / `pm:producesVoucherType`）在动作成功后于**单个事务**内回写业务库 `pmg` 的 `t_project` / `t_event` / `t_voucher`，操作本体只做鉴权 / 确认 / 转发 / 审计，不再「只写回执不回写」。`E2eTest` 已删除 `sqlSet` / `addVoucher` 夹具，改为直接断言回写结果（状态 / 里程碑 / 金额 / 日期 / 事件条数 / 凭证份数）。下文第 1、2、5 节中「外部桩只写 `t_ext_fact`、不回写 `t_project/t_voucher/t_event`」以及「51 行 / 1356 三元组」等为 T4-4 当时的基线口径，保留作为历史记录；当前基线见文末「七、2026-12-23 回写改造」。

## 一、测试设计

### 1. 宿主与协议
- 宿主以 `java -Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai -jar onto/app/mcp-server.jar`（工作目录仓库根）启动子进程，走换行分隔 JSON-RPC 2.0 / 显式 UTF-8 字节流。
- 握手序列：`initialize(2024-11-05)` → `notifications/initialized` → `tools/list` → `resources/list` → `resources/read ×2` → `ping`。
- 业务调用**只经 MCP 工具**：`pmg_context`、`pmg_instances`、`pmg_act`、`pmg_cards`（list/view）、`pmg_card_submit`、`pmg_card_cancel`；2 资源模板 `pmg://queries/actions`、`pmg://queries/action-fields` 原文与 `onto/conf/queries/*.rq` 一致。
- 断言宿主 stdout 仅含合法 JSON-RPC 帧（日志走 stderr），工具结果 `isError` 与服务端 `code` 语义一致。

### 2. 全链项目与阶段夹具
- E2E 自建项目固定 `project_code=E2E-CHAIN-001`（中文项目名，验证 UTF-8 全链路），**以 A-01 建档生成内部序号（本次运行 id=55）**；用例结束按 `project_id` 级联清理 `t_ext_fact`/`t_voucher`/`t_event`/`t_action_log`/`t_project`，并清理重复编号拒绝留痕（按 traceId）。
- **口径说明**：外部桩只写 `t_ext_fact`，不回写 `t_project/t_voucher/t_event`；业务库为权威源。阶段间由用例以 root 更新本项目状态列并**渐进挂载凭证**（每次只挂当前阶段所需凭证），使 G3 形状判据在真实 Ontop 虚拟图上被实际求值而非 SKIP 降级；每次 `applied` 均断言 `skipped` 为空（无 SKIP 降级）。
- 角色取自令牌（`t_user_token`）：`fzr01`（role-A，`jti-fzr01-test`）、`caiwu01`（role-C，`jti-caiwu01-test`）。

### 3. 用例顺序（`@Order`）
| 序 | 方法 | 覆盖 |
|---|---|---|
| 1 | `t01HostProbeHandshakeAndEndpointFingerprint` | 宿主探针握手 + 6 工具 2 资源逐字段比对金标准 + 资源原文 + stdout 纯净 + 端点指纹采集 |
| 2 | `t02McpContextAndInstancesToolsUsable` | `pmg_context`（定义库 14 动作）、`pmg_instances`（A-14 准入查询 + regNo 审计落库） |
| 3 | `t03SignRegisterCreatesProjectFromOpportunity` | 商机建档 → A-01 签约登记（出卡/视图/列表/回填/转发 draft）+ 重码 `project_code_duplicate` |
| 4 | `t04SignCompleteAdvancesToSigned` | A-04 签约完成（凭证形状生效）→ `state-sign-signed` |
| 5 | `t05FirstPaymentRegisterCancelAndComplete` | A-05 出卡→取消→重开→提交 + A-07 首付完成 → `state-first-paid` |
| 6 | `t06AcceptanceRegisterAndComplete` | A-08 验收登记 + A-10 验收完成 → `state-accept-passed` |
| 7 | `t07FinalPaymentRegisterAndComplete` | A-11 尾款登记 + A-13 尾款完成 → `state-final-paid` |
| 8 | `t08FullChainClosureAndAudit` | 业务库终态/四域回执/动作日志轨迹/Ontop 终态回读/审计落库 |

---

## 二、全链执行结果

| 阶段 | 动作（角色） | 关键参数 / 夹具推进 | 结果（MCP body） | `t_ext_fact`（domain/state/onto_state/ver） |
|---|---|---|---|---|
| 商机→签约登记 | A-01 签约登记（role-A fzr01） | `projectName=全链联调测试项目（商机→签约→首付→验收→尾款）`、`projectCode=E2E-CHAIN-001`、`stage=sign`、`amount=120000`、`date=2026-12-14`、`voucherId=HT-E2E-001`；受理即建档 id=55 → 确认卡 → `_confirm=true` 回填 | `need_input`（confirm 卡）→ `applied`；回执 `contract/draft/state-sign-unsigned`；`skipped=[]` | `contract / draft / state-sign-unsigned / 1` |
| 签约（重码负向） | A-01（role-A） | 同 `projectCode` 重复建档 | `isError=true`，`code=project_code_duplicate`，`stage=project`（HTTP 400 语义）；`t_project` 仍 1 行 | 不变 |
| 签约完成 | A-04 签约完成（role-A） | 夹具：`sign_state=state-sign-unsigned, milestone=ms-sign`；挂 `vtype-contract` 凭证 | `need_input` → `applied`；回执 `contract/effective/state-sign-signed`；幂等键 `55:sign:complete`；`skipped=[]`；夹具推进 `sign_state=state-sign-signed, milestone=ms-first` | `contract / effective / state-sign-signed / 2` |
| 首付登记 | A-05 首付登记（role-C caiwu01） | 首次出确认卡 `c1` → `pmg_card_cancel`（`cancelled`、`replayed=false`、视图 `closed`、无 `card_consumed`）→ 重开新卡 `c2` → `_confirm=true` | `need_input` → `cancelled` → `applied`；回执 `first/expecting/state-first-unpaid`；幂等键 `55:first`；`skipped=[]` | `first / expecting / state-first-unpaid / 1` |
| 首付完成 | A-07 首付完成（role-C） | 夹具：`first_state=state-first-unpaid`；挂 `vtype-first-invoice` 凭证；回填 `bankRef=BANK-E2E-001` | `need_input` → `applied`；回执 `first/received/state-first-paid`；幂等键 `55:first:complete`；`skipped=[]`；夹具推进 `first_state=state-first-paid` | `first / received / state-first-paid / 2` |
| 验收登记 | A-08 验收登记（role-A） | `amount=108000`、`date=2026-12-16`、`voucherId=YS-E2E-001` | `need_input` → `applied`；回执 `acceptance/pending/state-accept-pending`；幂等键 `55:accept`；`skipped=[]` | `acceptance / pending / state-accept-pending / 1` |
| 验收完成 | A-10 验收完成（role-A） | 夹具：`accept_state=state-accept-pending`；挂 `vtype-acceptance` 凭证；`conclusion` 默认 `pass` | `need_input` → `applied`；回执 `acceptance/passed/state-accept-passed`；幂等键 `55:accept:complete`；`skipped=[]`；夹具推进 `accept_state=state-accept-passed, milestone=ms-final` | `acceptance / passed / state-accept-passed / 2` |
| 尾款登记 | A-11 尾款登记（role-C） | `amount=12000`、`date=2026-12-17`、`voucherId=WP-E2E-001` | `need_input` → `applied`；回执 `final/expecting/state-final-unpaid`；幂等键 `55:final`；`skipped=[]` | `final / expecting / state-final-unpaid / 1` |
| 尾款完成 | A-13 尾款完成（role-C） | 夹具：`final_state=state-final-unpaid`；挂 `vtype-final-invoice` 凭证；回填 `bankRef=BANK-E2E-002` | `need_input` → `applied`；回执 `final/received/state-final-paid`；幂等键 `55:final:complete`；`skipped=[]`；夹具推进 `final_state=state-final-paid` | `final / received / state-final-paid / 2` |

### 终态与轨迹核验
- `t_project`（id=55）：`sign_state=state-sign-signed`、`first_state=state-first-paid`、`accept_state=state-accept-passed`、`final_state=state-final-paid`、`milestone=ms-final`。
- `t_action_log`（project_id=55）：`card_issue=9`（A-05 取消重开多 1 张）、`card_consumed=8`、`card_cancelled=1`、`forward_ok=8`、`gate_reject=0`、`forward_fail=0`；转发动作集合按序为 `A-01, A-04, A-05, A-07, A-08, A-10, A-11, A-13`。
- `pmg_instances`（role-A）读 Ontop 虚拟图返回同一项目四态与里程碑终态（URI 值以 `#state-sign-signed / #state-first-paid / #state-accept-passed / #state-final-paid / #ms-final` 结尾）；返回 `regNo` 在 `t_query_log` 有 `event_type=result, decision=allow, row_count=1` 记录。
- 用例结束清理核验：`t_project` 无 `E2E-CHAIN-001` 行；`t_ext_fact` 总数恢复 151；`t_voucher=0`、`t_event=0`；项目总数 51 与基线一致。

---

## 三、宿主探针与 6 工具 2 资源

| 项 | 结果 |
|---|---|
| 启动方式 | `java -Dfile.encoding=UTF-8 -jar onto/app/mcp-server.jar`（stdio，工作目录仓库根） |
| `initialize`（2024-11-05） | 与金标准 `result.initialize` 逐字段一致；`serverInfo.name=pmg-ontology-tools`、`version=1.3.0` |
| `tools/list` | 6 工具：`pmg_context, pmg_instances, pmg_act, pmg_cards, pmg_card_submit, pmg_card_cancel`，与金标准 `result.tools` 逐字段一致 |
| `resources/list` | 2 资源：`pmg://queries/actions`、`pmg://queries/action-fields`，与金标准 `result.resources` 逐字段一致 |
| `resources/read` | 2 模板均可读，`mimeType=application/sparql-query`，原文与 `onto/conf/queries/actions.rq`、`action-fields.rq` 一致（CRLF 归一后） |
| `ping` / stdout | 返回空对象；stdout 全部为合法 JSON-RPC 帧，无日志污染 |
| mcp-server 是否改动 | **无改动**；`onto/app/mcp-server.jar` SHA-256 = `04710b061ee0b1be051b3cee2c714a1adeeda989775a2306234c4e412076ce7f` |
| 工具实际使用 | 6 工具全部经由 E2E 实调：`pmg_context`（定义库 14 动作）、`pmg_instances`（2 次查询 + 终态回读）、`pmg_act`（8 动作 + 1 重码）、`pmg_cards`（view/list）、`pmg_card_submit`（8 次 applied）、`pmg_card_cancel`（1 次取消） |

---

## 四、端点指纹（实测采集）

采集时间：`2026-12-20T00:29:01+08:00`（`t01` 实测；`elapsedMs/logRows/openCards` 为当时快照，属动态字段）。
握手摘要：`initializeSha256=2582f5f3…c69b99`、`toolsSha256=d903c8f4…6f4f`、`resourcesSha256=7df11ab6…a23`（均与金标准一致）。

```json
{
  "capturedAt": "2026-12-20T00:29:01+08:00",
  "host": {
    "command": "java -Dfile.encoding=UTF-8 -jar onto/app/mcp-server.jar",
    "transport": "stdio",
    "protocolVersion": "2024-11-05",
    "tools": 6,
    "resources": 2,
    "initializeSha256": "2582f5f3f2e854cb9ddb39d2ca0a3e521f34880b653063c31dfaa6f0ebc69b99",
    "toolsSha256": "d903c8f4f40b19769ff55cb9f43252ea808d848cc632a1b78cb4136c50876f4f",
    "resourcesSha256": "7df11ab669eb4d99d593641dc15557f84fb4745bfe26d9ca2859b9fefe021a23",
    "golden": "svc-mcp-handshake.json 逐字段一致"
  },
  "endpoints": {
    "context-discover": {
      "base": "http://127.0.0.1:7301",
      "health": {
        "ok": true,
        "service": "pmg-t1-context",
        "repository": "http://127.0.0.1:3030/onto-def/sparql",
        "reachable": true,
        "version": "4.0.0",
        "versionSource": "owl:versionInfo(fallback)",
        "note": "无 manifest 元数据，版本取自本体 owl:versionInfo",
        "elapsedMs": 2
      }
    },
    "instances-query": {
      "base": "http://127.0.0.1:7302",
      "health": {
        "ok": true,
        "service": "pmg-t2-instances",
        "repository": "http://127.0.0.1:8080/sparql",
        "defRepository": "http://127.0.0.1:3030/onto-def/sparql",
        "reachable": true,
        "queryRoles": ["role-A", "role-B", "role-C"],
        "ontologyVersion": "4.0.0"
      }
    },
    "action-control": {
      "base": "http://127.0.0.1:7303",
      "health": {
        "ok": true,
        "actions": 13,
        "logRows": 366,
        "openCards": 3,
        "base": {
          "contract": "http://127.0.0.1:7311",
          "first": "http://127.0.0.1:7312",
          "acceptance": "http://127.0.0.1:7313",
          "final": "http://127.0.0.1:7314"
        }
      }
    },
    "ext-services": {
      "contract": {"ok": true, "service": "pmg-ext-services", "domain": "contract", "system": "contract"},
      "first": {"ok": true, "service": "pmg-ext-services", "domain": "first", "system": "fund"},
      "acceptance": {"ok": true, "service": "pmg-ext-services", "domain": "acceptance", "system": "acceptance"},
      "final": {"ok": true, "service": "pmg-ext-services", "domain": "final", "system": "fund"}
    },
    "fuseki": {"base": "http://127.0.0.1:3030", "dataset": "onto-def", "triples": "1356"},
    "ontop": {"base": "http://127.0.0.1:8080", "endpoint": "/sparql", "projects": "51"},
    "mariadb": {"container": "pmg-mysql", "db": "onto", "version": "11.8.8-MariaDB-ubu2404"}
  }
}
```

> 注：Fuseki `onto-def` 三元组 1356 为 T2-1b 推理后基线（RDFS 闭包 160 条已 EXPLAINED）；Ontop 项目数 51 与金标准一致。

---

## 五、完成标准核验

| 标准 | 证据 | 结果 |
|---|---|---|
| 全链状态码正确 | A-01/A-04/A-05/A-07/A-08/A-10/A-11/A-13 均 `need_input`（出卡）→ `applied`（HTTP 200 语义）；重码 `project_code_duplicate`（400 语义）；取消 `cancelled`；8 次回执 `ontoState` 与 `binding.json expect_onto` 一致；`skipped=[]` | ✅ |
| 宿主侧 6 工具 2 资源可用且无改动 | 握手/清单与 `svc-mcp-handshake.json` 逐字段一致；2 资源原文一致；6 工具全部经 E2E 实调；`mcp-server` 模块与 jar 零改动（jar SHA-256 已录） | ✅ |
| E2E 测试全绿 | `mvn -q -f onto/platform/pom.xml test -pl tests -am -Dtest=E2eTest -Dsurefire.failIfNoSpecifiedTests=false` → `Tests run: 8, Failures: 0, Errors: 0, Skipped: 0` | ✅ |
| 宿主探针握手成功 | `t01` 输出 `E2E_FINGERPRINT`；`initialize/tools/resources` 与金标准一致，`ping` 空对象，stdout 纯净 | ✅ |
| 全工程回归 | `mvn -f onto/platform/pom.xml test` → 模块 35 + suite 81 = **116/116**，0 失败 0 错误，BUILD SUCCESS（suite 分布：ActionControlTest 6 / ContextDiscoverTest 6 / E2eTest 8 / ExtServicesTest 17 / FaultInjectionTest 7 / InstancesQueryPoCTest 15 / InstancesQueryServiceTest 7 / McpServerTest 15） | ✅ |
| 差分无回归 | `python onto/scripts/diff_queries.py` → FAIL=0（A 0 + B 0）；`python onto/scripts/diff_services.py` → OK=12 FAIL=0，退出码 0 | ✅ |
| 数据复位 | E2E 清理后 `t_project=51`、`t_ext_fact=151`、`t_voucher=0`、`t_event=0`，无 `E2E-CHAIN-001` 残留 | ✅ |

---

## 六、发现与说明（遗留）

1. **A-01 幂等键实测为 `:sign`（非 `55:sign`）**：A-01 的 `projectId` 在签约登记族参数之外（建档后生成），`Gate.validate` 仅回传活动字段，导致本体模板 `{projectId}:sign` 中占位为空。核对旧原型 `graphdb/t3/api.py` 的 `handle_call → card_open → handle_card → _judge_and_forward` 为同一路径、同一口径（非本次迁移回归）；本轮按原型一致性保持不改，并在 E2E 中断言 `:sign` 以锁定现有行为。若需修正（建议在回填转发前把 `projectId` 放回校验后参数或让 `Binding.idemKey` 缺省取路径 project），需同步更新金标准与原型口径，另立变更处理。
2. **A-01 建档成功与重码路径已补齐自动化覆盖**：`t03` 通过 MCP/HTTP 实测建档成功（`applied`、`t_project` 新增 1 行、回执 `state-sign-unsigned`）与 `project_code_duplicate`（400 语义、`isError=true`、不新增行）；T4-1e 遗留的该条 HTTP 用例可视为由 E2E 覆盖。
3. **阶段夹具口径**：`ext-services` 只写 `t_ext_fact`，`t_project/t_voucher/t_event` 属权威业务库。E2E 以 root 推进阶段状态并渐进挂凭证，模拟权威侧随业务推进的更新；生产切换（T5）需明确权威业务库与外部系统的回写职责（见 `E2E报告.md` 本节与 T4-4 执行记录遗留）。
4. **`logRows`/`openCards` 为动态快照**：测试残留卡按 TTL 900s 自过期；`t_query_log` 审计为只追加，E2E 的查询审计行按设计保留。

---

## 七、2026-12-23 回写改造（业务事实由权威业务服务回写）

### 1. 改造内容
- **本体（`onto/conf/pmg-ontology-v4.ttl`，1492 triples）**
  - 新增 3 个写入声明谓词并逐动作挂载：`pm:writesProperty`（回写 t_project 属性）、`pm:producesEventType`（追加 t_event 事件类型）、`pm:producesVoucherType`（挂载 t_voucher 凭证类型）。
  - 补齐参数族：`params-sign-register` 增 `demandDept` / `workload` / `projectType`；`params-register` 增 `actualMeeting`；`params-change` 增 `amount` / `date` / `trackingInfo` / `actualMeeting`；`params-complete` 增 `conclusion`。
  - 标识规则：`eventNo = {projectCode}-E{n:03d}`（projectCode 为空用 `P{projectId}`），`voucherNo = {eventNo}-{n:02d}`。
  - 去除 A-04 / A-10 的「代建」：A-04 只写 sign_state + milestone(ms-sign→ms-first)，A-10 只写 accept_state + milestone(ms-accept→ms-final)（与 A-05 的 shape-first-absent、A-11 的 shape-final-absent 前置互斥）。
- **平台应用（`onto_actions`）**：`Binding` 透传白名单补 `demandDept` / `workload` / `projectType` / `actualMeeting` / `trackingInfo` / `projectName` / `projectCode` 等字段并带 `X-Onto-Operator`；`Binding.idemKey` 在参数缺 `projectId` 时回退路径 project（A-01 幂等键由 `:sign` 修正为 `{projectId}:sign`）。
- **外部四服务（`onto_connectors`，7311–7314）**：新增 `BizFactWriter`，按 `domain/verb` 在单个 JDBC 事务内完成 `t_project` 更新 + `t_event` 追加 + `t_voucher` 挂载/换票，状态类动作以「目标状态已存在」幂等；项目不存在时返回 409 `project_not_found` 并拒绝回写（不 500、不静默丢事实）。

### 2. 测试与回归（2026-12-23）
| 项 | 结果 |
|---|---|
| `E2eTest` | 8/8 通过；去掉夹具，新增 t_project / t_event / t_voucher 回写断言；t08 终态：t_event 8 条、t_voucher 4 份 |
| `OntoConnectorsTest` | 17/17 通过（新增合成项目 9001 业务库基线夹具与清理） |
| `OntoActionsTest` | 6/6 通过（l4E2e 前后复位项目 12/13/15 首付基线） |
| `McpServerTest` / `FaultInjectionTest` | 15/15、7/7 通过（A-05 用例选 `first_state IS NULL` 项目并在收尾清理） |
| `onto_tests` 全量 | 81/81 通过 |
| 基线 | Fuseki onto_def 1492 triples（重载后）；Ontop Project 52（与 t_project 行数一致）；t_event / t_voucher 在测试清理后为 0 |

### 3. 说明
- 原报告「A-01 幂等键实测为 `:sign`」已修正为 `{projectId}:sign`（见 `Binding.idemKey` 回退路径 project）。
- 原「阶段间由用例以 root 更新状态列并渐进挂凭证」的夹具口径不再需要：阶段推进与凭证挂载由外部服务回写真实发生。

---

## 八、2026-12-24 凭证时点调整（凭证改为完成时挂载，只需凭证号）

### 1. 口径变化（按业务确认）
- **登记动作不挂凭证、不带凭证号**（A-01 / A-05 / A-08 / A-11）：登记时凭证尚未产生；`params-sign-register` / `params-register` 删除 `voucherId`；`binding.json` 的 `required_extra` 去 `voucherId`；外部服务 `register` 的 `docNo` 改为可选。
- **变更动作不换票、不带凭证号**（A-02 / A-06 / A-09 / A-12）：`params-change` 删除 `voucherId`；`BizFactWriter` 的 `amendPayment` / `a09` 去掉换票块；`amend` 的 `docNo` 改为可选。
- **完成动作挂凭证、只需给凭证号**（A-04 / A-07 / A-10 / A-13）：`params-complete.voucherId` 必填（`minCount 1`），`Binding` 映射为外部 `docNo`；外部服务 `confirm` 仍要求凭证号；`BizFactWriter.insertVoucher` 直接以 `voucherId` 作 `t_voucher.voucher_no`（全局唯一；同项目同类型至多 1 张；跨项目/跨类型重号返回 409 `voucher_conflict` 并整事务回滚），`event_no` 取本次完成事件（`evt-*/act-complete`）。
- **作废（A-03）** 不再删除合同凭证（作废前置为未签约，此时尚无凭证）。
- **本体 TTL（`onto/conf/pmg-ontology-v4.ttl`，重载后 1,440 triples）**
  - `pm:producesVoucherType` 从 A-01 / A-05 / A-08 / A-11 移到 A-04（`vtype-contract`）/ A-07（`vtype-first-invoice`）/ A-10（`vtype-acceptance`）/ A-13（`vtype-final-invoice`）。
  - 4 个完成动作的 `pm:guardedBy` 去掉 `shape-voucher-*`（凭证不再作前置）；删除 4 个凭证前置形状；形状总数 22 → **18（6 业务 + 12 前置）**。
  - `pm:voucherNo` 规则改为「取完成动作入参 voucherId（全局唯一），随完成事件挂载」；`params-complete.voucherId` 描述改为完成凭证号。

### 2. 测试与回归
| 项 | 结果 |
|---|---|
| `E2eTest` | 8/8；A-01/A-05/A-08/A-11 后 `t_voucher` 对应类型为 0，A-04/A-07/A-10/A-13 后各挂 1 份且 `voucher_no` = 入参 voucherId、`event_no` = 该完成事件；终态仍为 t_event 8、t_voucher 4 |
| `OntoConnectorsTest` | 21/21（C01–C17 + C18–C21 完成续跑基线） |
| `OntoActionsTest` | 6/6（required_extra 去 voucherId；A-05 缺参清单为 amount/date 两项） |
| `McpServerTest` / `FaultInjectionTest` | 15/15、7/7 |
| `onto_tests` 全量 | **85/85 通过** |
| 基线 | Fuseki onto_def **1,440 triples**；`t_project` 53 行（含项目 49、验证项目 56），`t_event` 3、`t_voucher` 2（项目 56 旧规则数据 + 项目 49 合同凭证 `hanjian`） |

### 3. 手工 MCP 验证（2026-12-24，项目 58，session verify-vch-101438）
- A-01（不带 voucherId）：`applied`；`t_project` 字段完整（`sign_state=state-sign-unsigned`、`milestone=ms-sign`、`sign_amount=120000.00`），`t_event` 1 条（`VERIFY-VCH-101438-E001` / `evt-sign` / `act-register`），`t_voucher` 0 份。
- A-04（`voucherId=hanjian`）：`applied`；`sign_state=state-sign-signed`、`milestone=ms-first`、`first_state` 为空；`t_event` 追加 `VERIFY-VCH-101438-E002`（`evt-sign` / `act-complete`）；`t_voucher` 1 份：`voucher_no=hanjian`、`voucher_type=vtype-contract`、`belongs_stage=stage-sign`、`event_no=VERIFY-VCH-101438-E002`；Ontop 虚拟图读回 `projectHasDocument → voucher/hanjian`、`voucherType=vtype-contract`。
- 验证项目 58 已清理；项目 49（`BIZ-2026-03`，`state-sign-unsigned`，无事件无凭证）保持原样——新规则下 A-04 前置仅 `shape-sign-unsigned`，传入 `voucherId` 即可完成并挂合同凭证。

### 4. 完成动作续跑基线（迁移 / 历史项目，2026-12-24）
- **背景**：外部服务回执按 `(user_id, session_id, trace_id, domain, projectId)` 隔离（`t_audit_log.external.receipt`）。迁移 / 历史项目在平台无 A-01 登记留痕，A-04 等完成动作转发 `confirm` 时外部 `ExtStore.fetch` 为空，原实现对 `confirm` 直接返回 409 `state_conflict`（「尚无登记，不能完成」）。
- **口径（放宽外部 confirm，仅限完成动作）**：`ExtHandler` 在 `confirm` 且无外部回执时，调用 `BizFactWriter.confirmSeed(domain, pid)` 读取业务库项目现状；仅当项目存在且本域状态为可完成态（签约 `state-sign-unsigned` / 首付 `state-first-unpaid` / 验收 `state-accept-pending` / 尾款 `state-final-unpaid`，即 `stateMap[起始态]`）时，以 `version=0` 的合成基线（取业务库既有 `project_code` / 金额 / 日期）放行，本次完成写出 `version=1` 回执并回写业务事实；其余状态（已签约、已终态、项目不存在）仍返回 409 `state_conflict`。
- 幂等与冲突口径不变：同 `Idempotency-Key` 重放返回原回执；`If-Match` CAS、`voucher_no` 全局唯一（重号 409 `voucher_conflict`）、重复完成 409 `duplicate` 均保持。
- **代码**：`onto/platform/onto_connectors/.../BizFactWriter.java` 新增 `confirmSeed`；`ExtHandler.java` 新增 `seedConfirmRow` 并在 `confirm` 分支前补种基线。
- **测试**：`OntoConnectorsTest` 新增 C18（迁移项目签约完成补种 → 200/effective/version=1/业务库回写事件与凭证，二次完成 409 `duplicate`）、C19（迁移项目首付完成补种 → 200/received）、C20（业务库已签约态 → 409 `state_conflict`，不写业务库）、C21（项目不存在 → 409）；`onto_tests` 全量 **85/85 通过**。
- **项目 49 实测（MCP，`fzr01`，新 session/trace 无 A-01 回执）**：A-04 `params={projectId:49, stage:sign, amount:388575, date:2026-12-25, voucherId:hanjian, projectCode:BIZ-2026-03}` → 出确认卡 → 提交 → `applied`，回执 `contract/effective/state-sign-signed/version=1/docNo=hanjian`。业务库：`t_project.sign_state=state-sign-signed`、`milestone=ms-first`；`t_event` 1 条 `BIZ-2026-03-E001 / evt-sign / act-complete`；`t_voucher` 1 份 `voucher_no=hanjian`、`voucher_type=vtype-contract`、`belongs_stage=stage-sign`、`event_no=BIZ-2026-03-E001`。Ontop 读回 `project/49 pm:projectHasDocument voucher/hanjian`（`voucherNo=hanjian`、`voucherType=vtype-contract`）。
- 注：平台侧 A-04 卡片仍按 `binding.json` 的 `required_extra.A-04=["projectCode"]` 要求补入 `projectCode`（签约完成必填）；外部续跑基线只用业务库既有编码兜底 `confirm` 的 `projectCode` 缺省。

