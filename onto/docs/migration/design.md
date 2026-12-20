# 操作本体平台迁移技术设计（design）

> 变更包：`onto/docs/migration/design.md`　·　阶段：Phase 3 技术设计
> 依据：`docs/design/迁移实施方案_Jena_Fuseki_Ontop_Java17_Windows.html`（下称「方案」）、`proposal.md`、`S0-基线记录.md`
> 约束：本设计逐条追溯到 proposal 的 M1–M8；不引入 proposal 未支持的功能；用户指定技术栈严格遵守。
> 根路径：`D:\My_play\业务本体mcp研究\onto\`（唯一根目录，路径含中文，见 R5/§10）。
> **变更 N2 修订（2026-12-20）**：业务数据库由本地容器 `pmg-mysql`（MariaDB 11.8）迁至阿里云 MySQL 5.7.44（`47.92.224.221:33067`，库 `onto`；测试库 `onto_test`），本机不再依赖或管理该容器（已停止，完整快照见 `onto/backup/mysql/pmg-mysql-full-20261220-212624.sql`）。原设计 S-5/S-6/§5.3 中 `pmg-mysql`、3306、`127.0.0.1` 的数据库口径以 N2 为准；MySQL 5.7 不执行 CHECK 约束，由 `db/schema/04-check-triggers.sql` 的 BEFORE 触发器 `SIGNAL 1644` 补偿；会话时区固定 UTC（`sessionVariables=time_zone='+00:00'`）；连接启用 TLS（`sslMode=trust`）。N1/N2 后的**源码级现状设计**另见 `onto/docs/技术设计-业务本体平台详细设计.html`。详见 `变更-N2-数据库迁至阿里云.md`。

---

## 1. 技术选型及理由

| # | 选型 | 结论 | 理由 | 不选其他方案的原因 |
|---|---|---|---|---|
| S-1 | 运行期语言 | Java 17 | 满足「所有程序用 Java」字面约束；Fuseki/Ontop 本身即 Java，栈统一 | 保留 Python 服务违反约束，且跨栈运维成本更高 |
| S-2 | Web 框架 | Spring Boot 3.3.x（fat jar） | Java 17 基线、单文件部署、WinSW 托管成熟、团队可维护性最佳 | Javalin/Jetty 需自建配置校验；纯 JDK HttpServer 仅适合单端点服务，不统一 |
| S-3 | 图数据库（定义库） | Fuseki 5.6.0 + TDB2 数据集 `onto-def` | 方案锁定版本；Java 原生；端点 `/onto-def/sparql` | Jena 6.x 未评估（proposal §10 明确不做）；GraphDB 需替换 |
| S-4 | 虚拟图（实例库） | Ontop 5.1.0 endpoint，端口 8080 | 方案锁定版本；复用 `vkg.obda`/`pmg-ontology-v4.ttl`/`vkg.properties` | 升 5.5.0 需重跑否定类与 SERVICE 负向用例，风险不可控（R7） |
| S-5 | 业务数据库 | 沿用 Docker 容器 `pmg-mysql`（MariaDB 11.8），容器内建单库 `onto` | 用户决策：沿用容器、不新建本机 MySQL；Phase 2 决策 2：仍按单库 onto（**N2 修订：已迁至阿里云 MySQL 5.7.44 `47.92.224.221:33067`，单库 `onto` + 测试库 `onto_test`，见变更 N2**） | 新建 MySQL 8.4 本机实例被否决；本机 8.4.9 未初始化且 3306 已被容器占用 |
| S-6 | JDBC 驱动 | MariaDB Connector/J 3.x（`jdbc:mariadb://`）；Ontop 侧不识别时备 Connector/J 9.x | 官方推荐、与 MariaDB 11.8 匹配；9.x 已就位于 `onto/runtime/ontop-5.1.0/jdbc/` | `jdbc:mysql://`（MySQL 驱动）在 MariaDB 上有兼容差异，仅作 Ontop 兜底 |
| S-7 | 连接池 | HikariCP（Spring Boot 默认），maximumPoolSize 8–10 | 轻量、稳定、与 Spring Boot 集成好；支撑 100 并发不耗尽 | 不用 DBCP/C3P0（无优势）；不自建池（重复造轮子） |
| S-8 | 推理策略 | 默认无推理装载；差异出现时物化 domain/range 闭包，RDFS 次选 | 方案 R1：v4 本体 `subClassOf`/`equivalentClass` 均为 0，仅 51/50 处 domain/range，无推理大概率足够 | 不用 owl2-rl-optimized（现网配置但实际无推理收益）；不启用全量推理（扩大范围） |
| S-9 | SHACL 校验 | 应用层自研 `ShaclGate`（原样移植 4 类模式） | 保持 G3 判定语义与拒绝理由 `failures[]` 逐字段一致 | 不用 jena-shacl——扩大校验范围、改判定语义，属另一需求（方案改造点 7 / proposal §10 第 4 条） |
| S-10 | 测试 | JUnit 5，172 项 1:1 迁移，连接真实端点 | 满足 M7；桩仅用于负向用例 | 不用 Python 测试（违反全 Java）；不桩自证（proposal §8） |
| S-11 | 服务托管 | WinSW（Windows Service Wrapper） | 方案 §5 S5 指定；成熟稳定 | 不用 `sc.exe` 直接注册（缺日志/重启策略） |
| S-12 | MCP 传输 | stdio，换行分隔 JSON-RPC 2.0，`System.in/out` 字节流 + 显式 UTF-8 | 规避 Java 17 Windows 默认 GBK；保持 6 工具 2 资源契约 | 不用 `System.out` 文本流（GBK 乱码）；不注册 Windows 服务（宿主按需启动） |

---

## 2. 总体架构

```
┌──────────────────────────── Windows 宿主（127.0.0.1）─────────────────────────────┐
│                                                                                  │
│  Agent 宿主 ──stdio──> [onto-mcp.jar:6 工具/2 资源]                             │
│       │                       │ HTTP                                              │
│       └──────────┬────────────┴──────────┬──────────────┐                        │
│                  v                       v              v                        │
│         [onto-context:7301]  [onto-instances:7302] [onto-actions:7303]     │
│                  │                       │              │                        │
│                  │ SPARQL                │ SPARQL       │ HTTP(binding)          │
│                  v                       v              v                        │
│         [Fuseki:3030 /onto-def]  [Ontop:8080 /sparql] [onto-connectors:7311-14]     │
│                  │                       │              │                        │
│                  │ TDB2                  │ SQL          │ JDBC                   │
│                  v                       v              v                        │
│           [data/fuseki-data]      [阿里云 MySQL 5.7 :33067 / onto + onto_test]    │
│                                          ^                                       │
│                                          │ JDBC (表级授权)                        │
│                        [onto-context / onto-instances / onto-actions]      │
└──────────────────────────────────────────────────────────────────────────────────┘
```

**运行单元（8 个）**：7 个常驻（MariaDB 容器、Fuseki、Ontop、三个业务服务、onto-connectors），1 个按需（MCP stdio）。全部只绑 `127.0.0.1`。

**关键端口变更**：现网 GraphDB 单一 7200 拆为 **Fuseki 3030 + Ontop 8080**；业务服务 7301/7302/7303 与外部桩 7311–7314 端口不变。设计以新端口为准（金标准抓取时旧栈仍用 7200，差分脚本需按端点分别配置）。

**启动顺序**（WinSW 依赖链，N2 现状）：`远端 MySQL 就绪（TCP 47.92.224.221:33067 + onto-admin db-ping） → Fuseki → Ontop → OntoConnectors → OntoActions → OntoInstances → OntoContext`；MCP 由宿主按需启动。

---

## 3. 模块划分与职责

> 变更 N1（2026-12-20）：模块、服务、MCP 工具/资源与 HTTP 路径已统一为 `onto` 命名空间，本表及 §6、§11 已同步；完整映射与验证见 `变更-N1-通用能力命名统一.md`。

| 模块（artifact） | 职责边界 | 对外接口 | 依赖 | 对应 proposal |
|---|---|---|---|---|
| `onto-common` | SPARQL 守卫、SparqlHttpClient、错误码映射、JDBC/身份、JSON 信封；不含业务语义 | Java API（公共库） | HikariCP、Jackson | M6/M7 基础 |
| `onto-context` | 上下文查询（T1）：`/onto/context` 单条 SPARQL；标签相似度 LabelIndex；`/health` | POST `/onto/context`、GET `/health` | onto-common、Fuseki | M6 |
| `onto-instances` | 实例查询（T2）：`/onto/instances` 令牌解析、A-14 角色准入、限额、`rewrite_not_exists`、审计 register/result | POST `/onto/instances`、GET `/health` | onto-common、Ontop、onto（治理/审计表） | M6 |
| `onto-actions` | 行动控制（T3）：G1/G2/G3 判定、13 动作、卡片状态机、授权码、binding 转发、动作日志 | 见 §6 | onto-common、Fuseki、Ontop、onto、onto-connectors | M6 |
| `onto-connectors` | 四连接器（合同/首付/验收/尾款），单进程多端口，`t_ext_fact` upsert/幂等/回执 | GET `/facts/{id}` + 各域专用路径 × 4 | onto（业务表） | M6 |
| `onto-mcp` | stdio JSON-RPC 2.0，6 工具 2 资源，UTF-8 流 | stdio（见 §6） | onto-common、onto-context、onto-actions（HTTP） | M6 |
| `onto-admin` | 本体装载、健康检查、重载、造数 | CLI 子命令 | onto-common、Fuseki、onto | M6（可选） |
| `onto-tests` | 116 项 JUnit 5 用例（模块单测 35 + 集成/E2E/故障注入/MCP 81）、差分/故障注入/E2E | JUnit 5 | 全部模块 + 真实端点（测试库 `onto_test`） | M7 |

**模块间依赖原则**：`onto-common` 先行；业务模块只依赖 `onto-common` 与对外端点，不互相直接调用 Java 对象；MCP 经 HTTP 调业务服务，保持与现网一致的进程边界。

---

## 4. 端到端数据流

以「A-01 签约登记，触发 HITL 卡片」为例（覆盖 M6 全链）：

1. **发现**：宿主启动 `onto-mcp.jar`（stdio），`initialize` → `tools/list`/`resources/list`（6 工具 2 资源）。
2. **规划**：宿主调 `onto_context`（参 `resources/read` 回读的 `onto://queries/actions` 模板）→ `onto-mcp` 转 POST `/onto/context` → `onto-context` → Fuseki `/onto-def/sparql` → 返回动作清单。
3. **取字段规格**：宿主调 `resources/read onto://queries/action-fields`（替换 A-01 占位）→ `onto_context` → 回读字段规格。
4. **执行动作**：宿主调 `onto_actions(A-01, params)` → `onto-mcp` 转 POST `/onto/actions/A-01` → `onto-actions`：
   - G1 规格加载 → G2 ODRL 判权（角色来自令牌/本体映射）→ G3 ShaclGate（形状判据）；
   - 前置形状不满足或需补录 → 出卡（HITL），返回 `status=need_input, cardId`。
5. **HITL 回路**：宿主调 `onto_card_view(op=list/view)` 查卡 → 人工补录 → `onto_card_submit`/`onto_card_cancel` 提交/取消；
   - 卡片一次性消费依赖 `UNIQUE(card_id,event_type)` 的 1062；
   - 审计经 `CALL sp_audit_append` 写链（FOR UPDATE + SHA2 + 锚点）。
6. **外部协同**：动作转发经 `binding.json` 到 `onto-connectors` 对应端口 → 写 `t_ext_fact`（幂等键 1062）→ 回执。
7. **结果返回**：全链状态码/错误码按 §8 映射，逐层回传宿主。

**关键约束**：步骤 3 的 `resources/read` 原文须与金标准字节一致（S0 `svc-mcp-handshake.json`）；步骤 4/5 的写端点不做逐字段差分，改验契约与不变量（Phase 2 决策 3）。

---

## 5. 核心数据结构

### 5.1 数据库（生产 `onto` + 测试 `onto_test`；13 表 + 1 视图 + 2 过程 + 13 触发器，N2 现状）

| 分类 | 对象 | 说明 |
|---|---|---|
| 业务 6 表 | `t_project` / `t_event` / `t_voucher` / `t_ext_fact` / `t_action_log` / `bkn_project_test` | 表名不变；`t_project.id` 为内部序号（BIGINT AUTO_INCREMENT），`project_code` 可空非空唯一 |
| 治理 4 表 | `t_user_token` / `t_query_role` / `t_gate_config` / `t_authz_scope` | 身份/角色/闸门/授权域 |
| 审计 3 表 | `t_query_log` / `t_audit_head` / `t_audit_anchor` | `slots_json`/`scope_json` 为 LONGTEXT 原文；哈希链 C7/C8 |
| 视图 | `v_query_state` | 跨库引用 `pmg_gov.t_gate_config` → 同库 `t_gate_config` |
| 过程 | `sp_audit_append`（FOR UPDATE 锁链头 + SHA2）、`sp_audit_anchor` | SECURITY DEFINER，root 定义 |
| 触发器 | `trg_query_log_no_update` / `trg_query_log_no_delete`（审计只追加）+ `04-check-triggers.sql` 11 个 BEFORE INSERT/UPDATE CHECK 补偿触发器 | 均 `SIGNAL SQLSTATE '45000'`（errno 1644）：审计触发器文案 `AUDIT_APPEND_ONLY`，CHECK 触发器文案 `CHECK_FAILED: <约束名>` |

**DDL 导入策略（N2 现状）**：`01-business.sql`（业务 6 表）→ `02-governance.sql`（治理 4 表）→ `03-audit.sql`（审计 3 表 + 视图 + 2 过程 + 2 审计触发器）→ `04-check-triggers.sql`（11 个 CHECK 补偿触发器），均经 `onto-admin db-run --file <sql> --database <onto|onto_test>` 执行（支持 `DELIMITER` 块与引号/注释感知切句）；库名/口令由 `00-grants.sql`、`00-grants-tables.sql` 占位符经 `apply_grants.py` 渲染。

### 5.2 图数据集

- `onto-def`（Fuseki TDB2）：装载 `pmg-ontology-v4.ttl`，端点 `/onto-def/sparql`；三元组数基线 **1356**（2026-12-20 健康检查实测 `triples=1356`）。
- Ontop 虚拟图：`vkg.obda` 8 条源 SQL 无库前缀；`vkg.properties` 为占位符模板，由 `render_vkg_properties.py` 按 `conf/db.env` 渲染为 `vkg.properties.local`（远端 `47.92.224.221:33067/onto`，`onto_ro`，`sslMode=trust`，`sessionVariables=time_zone='+00:00'`）。

### 5.3 关键配置键映射

| 现网键 | 目标键 | 现网值 | 目标值 |
|---|---|---|---|
| `PMG_GRAPHDB_DEF`/`T3_DEF` | `CD_DEF`/`AC_DEF` | `…:7200/repositories/pmg-def` | `http://127.0.0.1:3030/onto-def/sparql` |
| `PMG_GRAPHDB_VKG`/`T3_VKG` | `CD_VKG`/`AC_VKG` | `…:7200/repositories/pmg-vkg` | `http://127.0.0.1:8080/sparql` |
| `PMG_MYSQL_CONTAINER` | `DB_URL`/`DB_USER`/`DB_PASSWORD`（Java 侧经 `DbConfig` 读 `conf/db.env`） | docker exec，三库 | `jdbc:mariadb://47.92.224.221:33067/onto?useUnicode=true&characterEncoding=utf8&sslMode=trust&sessionVariables=time_zone='+00:00'`（四账号口令取自 `conf/db.env`；Ontop 用 `onto_ro` + 同一主机端口） |
| `T1_BASE`/`T2_BASE`/`T3_BASE` | `CD_BASE`/`IQ_BASE`/`AC_BASE` | 7301/7302/7303 | 不变 |
| `binding.json base` | 同 | 7311–7314 | 不变，外置 `onto/conf/binding.json` |
| MCP 宿主 command | 同 | `python graphdb/mcp_server.py` | `java -Dfile.encoding=UTF-8 -jar "…\onto\app\onto-mcp.jar"` |

---

## 6. 关键接口设计

### 6.1 HTTP 服务（端口不变，契约不变）

| 服务 | 方法 路径 | 请求 | 响应/错误码 | 对应金标准 |
|---|---|---|---|---|
| onto-context | GET `/health` | — | `{ok,service,repository,reachable,version,elapsedMs}` | `svc-t1-health` |
| onto-context | POST `/onto/context` | `{sparql}` | `{rowCount,bindings,elapsedMs}`；400 `query_invalid` / 503 / 504 | `svc-t1-context` |
| onto-instances | GET `/health` | — | `{ok,service,queryRoles,ontologyVersion}` | `svc-t2-health` |
| onto-instances | POST `/onto/instances` | `{sparql,operatorId,tokenJti}` | `{bindings,...}`；403 越权 / 502 `rewrite_unavailable` / 503 / 504 | `svc-t2-instances` |
| onto-actions | GET `/health` | — | `{ok,actions,logRows,openCards,base}` | `svc-t3-health` |
| onto-actions | GET `/onto/actions` | — | `{actions:[...]}`（13 动作） | `svc-t3-actions` |
| onto-actions | GET `/onto/cards` | `?operator&state&limit` | `{count,state,cards}` | `svc-t3-cards-open` |
| onto-actions | GET `/onto/cards/{cardId}` | — | 卡片详情 / 404 | 写端点* |
| onto-actions | POST `/onto/actions/{A-nn}` | `{operator,params}` | `{status,cardId?,...}` | 写端点* |
| onto-actions | POST `/onto/actions/{A-nn}/card` | `{operator,fields}` | 提交结果 / 1062 冲突 | 写端点* |
| onto-actions | POST `/onto/actions/{A-nn}/card/cancel` | `{operator}` | 取消结果 | 写端点* |
| onto-actions | POST `/onto/actions/authcodes` | `{...}` | 授权码 | 写端点* |
| onto-connectors | GET `/facts/{project_id}` | 路径参数 | `{status,authoritative:{...},...}` × 4 域 | `svc-ext-7311..14` |

\* 写端点不做逐字段差分，改验契约与不变量（§8 / Phase 2 决策 3）。

### 6.2 MCP 工具（6 工具 2 资源，契约见 `svc-mcp-handshake.json`）

| 类型 | 名称 | 说明 |
|---|---|---|
| tool | `onto_context` | 单条 SPARQL 上下文查询 |
| tool | `onto_instances` | 实例查询（含角色准入） |
| tool | `onto_actions` | 执行动作 |
| tool | `onto_card_view` | `op=list\|view` 读合并卡片 |
| tool | `onto_card_submit` | 提交卡片（写） |
| tool | `onto_card_cancel` | 取消卡片（写） |
| resource | `onto://queries/actions` | 动作清单查询模板（`application/sparql-query`） |
| resource | `onto://queries/action-fields` | 字段规格查询模板（`application/sparql-query`） |

**stdio 契约**：换行分隔 JSON-RPC 2.0；`System.in/out` 字节流 + 显式 UTF-8；日志走 stderr；协议错误 `-32601`（方法未找到）/`-32602`（参数无效）；业务拒绝 `result.isError=true` 携带 `code`。

### 6.3 统一错误信封与错误码

- 公共错误信封由 `onto-common` 定义，字段与现网 JSON 一致（不新增字段）。
- 上游异常映射（方案改造点 4 / R4）：Fuseki 语法/语义错 → 400 `query_invalid`；Ontop 不支持构造/重写失败 → 502 `rewrite_unavailable`；连不上 → 503 `dependency_unavailable`；超时 → 504 `timeout`；**禁止裸 500**。
- SQL 异常映射：1062 → 幂等冲突（卡片一次性消费、ext upsert）；1142 → 权限拒；1644（SIGNAL 45000）→ 审计拒改。

---

## 7. 状态流转

### 7.1 HITL 卡片状态机

```
       出卡            提交(submit)            消费成功
  (none) ────> [open] ─────────────> [consumed] ────> 终态
                │
                ├── 取消(cancel) ────> [cancelled]
                └── TTL 到期 ────────> [expired]
```

- 状态由 `t_action_log` 事件推导，TTL 900 秒；`UNIQUE(card_id,event_type)` 保证一次性消费（1062）。
- 写端点验收：验状态机迁移合法性、字段集、幂等语义，不比对 `cardId`/时间戳精确值。

### 7.2 审计链状态

```
  sp_audit_append: SELECT 链头 FOR UPDATE → SHA2(上一哈希 + 本条原文) → 写 t_query_log → 更新 t_audit_head
  sp_audit_anchor: 运维 root 每日执行，写 t_audit_anchor（不授应用账号）
```

迁移后以旧 `t_audit_head.last_seq/last_hash` 为链头种子（M4），C7/C8 自校验通过。

### 7.3 迁移阶段门（S0–S5）

`S0 基线 → S1 数据库 → S2 图运行层 → S3 服务重写 → S4 测试回归 → S5 服务化切换`；每阶段出口判据通过后进入下一阶段，失败即回退。

---

## 8. 错误处理

| 分类 | 场景（对应 proposal §8） | 处理 | 对应设计 |
|---|---|---|---|
| 可重试 | 上游端点临时不可达/超时 | 503/504，客户端退避重试；不写状态 | §6.3 |
| 可重试 | 连接池瞬时耗尽 | HikariCP 排队 + 超时，返回 503 | S-7 |
| 不可重试 | SPARQL 语法错 | 400 `query_invalid` | §6.3 |
| 不可重试 | Ontop 不支持构造 | 502 `rewrite_unavailable`；`rewrite_not_exists` 改写保留 | §1 S-9 / 改造点 8 |
| 不可重试 | 权限不足/越权 | 403 / 1142；表级授权隔离 | §9 |
| 不可重试 | 审计表直接改 | 触发器 45000 拒改；锚点仅运维 | §7.2 |
| 降级 | 推理差异致类型断言缺失 | 物化 domain/range 闭包，RDFS 次选 | S-8 / R1 |
| 降级 | Ontop 驱动不识别 | 退 Connector/J 9.x 连同实例 | S-6 / R2 |
| 降级 | 中文路径组件失败 | 8.3 短路径或 ASCII 别名目录 | §10 / R5 |
| 并发 | 双击同一卡 | 1062，仅一方成功 | §7.1 |
| 差分 | 字段级不一致 | 定位改造点修复或书面解释，不得跳过 | M7 / A5 |

**写端点验收隔离**（Phase 2 决策 3）：写状态端点（执行动作/卡片/授权码）的响应含 UUID/TTL 时间戳，不纳入逐字段差分；改验「错误码、状态机迁移、字段集、幂等语义、审计链落库结果」，与 M7 响应级差分分离。

---

## 9. 权限、安全与隐私

### 9.1 表级授权矩阵（替代库级隔离）

| 账号 | 授权范围（限 `onto` 库内） | 用途 | 不授予 |
|---|---|---|---|
| `onto_app` | 业务 6 表 SELECT/INSERT/UPDATE/DELETE | onto-actions / onto-connectors 写路径（替代 root 直连） | 治理/审计表、DDL/TRIGGER/GRANT |
| `onto_ro` | 业务 6 表 SELECT | onto-instances、Ontop 虚拟图、报表 | 治理表（尤其 `t_user_token.token_jti`）、审计表 |
| `onto_gov_app` | 治理 4 表 SELECT | 身份解析、角色准入、闸门配置 | 业务表、审计表 |
| `onto_audit_app` | 审计 3 表 SELECT + `EXECUTE ON PROCEDURE onto.sp_audit_append` | 事前登记/结果写入（经过程） | 审计表 INSERT/UPDATE/DELETE；`sp_audit_anchor` |

### 9.2 安全约束

- **最小权限**：禁止 `ON onto.*` 库级授权；应用账号无 `CREATE/ALTER/DROP/TRIGGER/GRANT`；过程保持 `SECURITY DEFINER`（容器 root 定义）。
- **锚点隔离**：`sp_audit_anchor` 仅运维以 root 执行，不授应用账号，防应用侧伪造锚点。
- **口令**：不写死；首次安装生成随机口令注入服务环境变量/凭据管理；root 仅初始化用。
- **网络**：全部服务只绑 `127.0.0.1`；MCP stdio 不经网络。
- **敏感数据**：`t_user_token.token_jti` 仅治理账号可见，业务查询账号 `onto_ro` 不可见（A3 负向用例验证 1142）。
- **本体资产**：词表 `pmg:`、文件 `pmg-ontology-v4.ttl` 名称与语义不变（proposal §10 第 4 条）。

---

## 10. 性能考虑与降级方案

| 项 | 预估/策略 | 降级 |
|---|---|---|
| 服务内存 | Spring Boot 每服务 200–350 MB；目标机 4 核 8 GB | 若内存紧张，单端点服务（onto-context）可换 Jetty/JDK HttpServer 压至 80–120 MB（不改变任务划分） |
| 连接池 | HikariCP maxPoolSize 8–10；100 并发不耗尽/死锁 | 排队超时 → 503 |
| 推理 | 默认无推理；本体无 `subClassOf`，查询开销低 | 差异出现才物化闭包/RDFS |
| 标签索引 | 启动/定时拉标签语料进内存，token 重叠 + 编辑距离 top-N | top-5 命中不降（旧分数基线 0.573/0.858 不沿用） |
| 中文路径 | UTF-8 全链路、路径双引号、`-Dfile.encoding=UTF-8` | 失败改 8.3 短路径或 ASCII 别名目录 |
| 切换窗口 | 短停写 + 全量备份；历史按 `seq` 升序原文回灌 | 30 分钟内回退旧栈且数据不丢（A11） |

---

## 11. 目录结构

`D:\My_play\业务本体mcp研究\onto\` 唯一根目录（路径含中文）。全部迁移相关文件分类归入此根，9 个一级目录：

```
onto/
├─ platform\          源码工程（Maven 3.9 多模块，父 POM artifactId=onto-platform）
│  ├─ pom.xml         父 POM：Spring Boot 3.3.x BOM、Jackson、HikariCP、JUnit 5
│  ├─ onto-common\         公共库
│  ├─ onto-context\ / onto-instances\ / onto-actions\ / onto-connectors\
│  ├─ onto-mcp\ / onto-admin\ / onto-tests\
├─ runtime\           第三方运行时（原样解压不修改）
│  ├─ fuseki-5.6.0\ / ontop-5.1.0\（含 jdbc\ Connector/J）
├─ app\               自研 fat jar × 6（由 platform\<module>\target\ 拷入）
├─ conf\              application*.yml、onto-def.ttl、vkg.obda/pmg-ontology-v4.ttl/vkg.properties、binding.json
├─ data\              fuseki-data\（TDB2）、logs\
├─ db\                schema\*.sql（DDL/过程/触发器）、seed\*.sql
├─ scripts\           install-services.ps1 / start-all.ps1 / stop-all.ps1 / healthcheck.ps1 / backup.ps1
│                     + capture_golden.py / capture_golden_services.py（金标准抓取）
├─ backup\            mysql\ / tdb2\ / rollback\
└─ docs\              本实施方案、接口契约、SDD 变更包（migration\）、部署/运行手册、验收与演练记录
```

**约定**：`mvn package` 产物从 `platform\<module>\target\` 拷入 `app\` 后由 WinSW 启动，运行期不访问 `platform\`；生产机最小化发布仅需运行区六目录（runtime/app/conf/data/db/scripts）；开发/构建机保留全区。依赖包（jar/tar.gz/zip）不入库（`.gitignore`）。

> 注：Phase 2 决策 1 已把原临时 `D:\onto\` 的变更包（S0 记录/35 金标准/2 脚本/Connector/J）迁入本根；`D:\onto\` 不再作为落点。Connector/J jar 暂置 `runtime/ontop-5.1.0/jdbc/`（不可入库，需在实施时确认路径）。

---

## 12. 需求-方案对应关系

| proposal 需求 | design 章节 | 覆盖说明 |
|---|---|---|
| M1 冻结现网基线 | §5.2/§6.2/§11 | 金标准 35 组已抓（S0）；三元组基线 1516；MCP 6 工具 2 资源清单；命名/版本清单继承方案 §2.1 |
| M2 Maven 骨架 | §1 S-2、§11 | 父 POM + 8 模块（onto-common + 6 服务 + onto-tests），`mvn -q package` 可编译 |
| M3 单库 onto + 四账号 | §5.1/§9.1 | 三库合并 DDL、跨库去前缀、13 表 + 视图 + 过程/触发器、表级授权矩阵（Phase 2 决策 2：单库 onto） |
| M4 历史审计链延续 | §7.2 | 旧 `t_audit_head` 链头种子、LONGTEXT 原文回灌、C7/C8 自校验 |
| M5 图运行层落地 | §1 S-3/S-4/S-8、§5.2、§8 | Fuseki onto-def + Ontop；三元组 1516 差分；推理降级；NOT EXISTS/SERVICE 行为 |
| M6 五服务 + CLI 全 Java | §1 S-1/S-2、§3、§6 | 6 fat jar；接口/JSON/错误码不变；MCP stdio 6 工具 2 资源；中文 UTF-8 |
| M7 172 项 JUnit + 差分 | §1 S-10、§6.3、§8 | 172 项 1:1；真实端点；差分 0 未解释；故障注入；写端点验契约（Phase 2 决策 3） |
| M8 服务化与切换 | §2 启动顺序、§10 | WinSW 依赖链、PowerShell 脚本、中文路径冒烟、切换/回退演练 30 分钟 |
| P0-3 接口契约 | §6 全节 | 6 服务端点 + MCP 6 工具 2 资源的请求/响应/错误码（基于 35 组金标准） |
| P0-4 用例清单 | §6.1 表 + 方案 §7 | 6/7/15/17/112/15 分布已列；ID→请求→期望明细待 tasks 阶段补全 |
| P0-5 审计链接续 | §7.2 | 链头种子 + 短停写 + 回灌不重算哈希 |
| P0-6 口令管理 | §9.2 | 随机口令 + 环境变量 + root 仅初始化 |

**红线自检**：本设计未引入 proposal 未支持的功能；技术栈严格遵循用户指定（Java 17/Fuseki 5.6.0/Ontop 5.1.0/MariaDB 容器/Spring Boot 3.3.x）；三项 Phase 2 决策已落文（落点工作区 onto、单库 onto、写端点验契约）。

---

> 门禁：design 完成后进入 Phase 4（UI 项目才需 layouts，本项目无 UI 跳过）→ Phase 5 生成 tasks.md/project_rules.md → Phase 6 五文档一致性检查。确认后进入实现。
