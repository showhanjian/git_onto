# T4-4 E2E 与 MCP 宿主联调报告

- 任务：T4-4 E2E 与 MCP 宿主联调　P0
- 执行时间：2026-12-20（凌晨）
- 被测对象：全 Java 新栈（context-discover :7301、instances-query :7302、action-control :7303、ext-services :7311–7314、Fuseki :3030/onto-def、Ontop :8080/sparql、MariaDB 容器 `pmg-mysql`/单库 `onto`）
- 宿主实现：`onto/platform/tests/src/test/java/org/onto/tests/E2eTest.java`（8 个有序 `@Test`）
- 结论：**通过**。全链（商机建档→签约→首付→验收→尾款）8 次写动作均按预期状态码与权威回执推进；宿主侧经 `java -jar onto/app/mcp-server.jar` 走 stdio，6 工具 2 资源与金标准 `svc-mcp-handshake.json` 逐字段一致且 mcp-server 未改动；E2E 8/8、全工程 116/116 通过，差分回归结论不变（FAIL=0 / 12/12 OK）。

---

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
