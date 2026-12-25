# MCP 宿主配置说明（stdio）

> 适用：业务本体平台 Java 版 MCP 服务（`onto/app/onto_mcp.jar`，T3-6/T3-8）
> 依据：`docs/migration/design.md`（§5.3、§6.2、§8）、`docs/migration/服务清单.md`、`T4-4 执行记录`
> 配套：`部署手册.md`、`运行手册.md`

---

## 1. 概述与工作方式

- **形态**：独立 Java 进程，经 **stdio** 与宿主通信（换行分隔 JSON-RPC 2.0，UTF-8 字节流）；不监听任何网络端口。
- **定位**：薄适配层（`Backend`），只做协议分发与 HTTP 转发；授权、参数校验、闸门判定全部在后端服务完成，不复制判定规则。
- **后端依赖**（需已启动，`healthcheck.ps1` 7/7 UP）：
  - onto_context `http://127.0.0.1:7301`（`onto_context`、资源模板辅助）
  - onto_instances `http://127.0.0.1:7302`（`onto_instances`）
  - onto_actions `http://127.0.0.1:7303`（`onto_actions`/`onto_card_view`/`onto_card_submit`/`onto_card_cancel`）
- **输出约定**：stdout 仅输出 JSON-RPC 帧；日志一律 stderr（`[mcp]` 前缀），避免污染协议流。
- **协议版本**：支持 `2024-11-05` 与 `2025-03-26`（未知版本回退 `2024-11-05`）；`serverInfo = onto_tools / 2.0.0`；能力声明 `tools.listChanged=false`、`resources.listChanged=false`。

---

## 2. 前置条件

| 项 | 要求 | 核验 |
|---|---|---|
| JDK | Java 17（`C:\Program Files\Java\jdk-17\bin\java.exe`） | `java -version` |
| MCP 包 | `onto\app\onto_mcp.jar`（构建产物，不入库；由 `mvn package` 拷入） | 文件存在 |
| 资源模板 | `onto\conf\queries\actions.rq`、`action-fields.rq` | 文件存在；或通过 `MCP_QUERIES_DIR` 指定目录 |
| 后端服务 | 7301/7302/7303 已健康（建议 7/7 UP） | `healthcheck.ps1` 返回 0 |
| 权限 | 宿主进程可读写 `onto\conf\queries` 及执行 java.exe | 宿主配置的 `command` 路径可执行 |

---

## 3. 宿主配置

### 3.1 通用配置示例（`mcpServers` 格式）

在宿主配置文件中加入（路径按实际部署位置，示例为本机唯一根目录；JSON 中反斜杠需双写）：

```json
{
  "mcpServers": {
    "onto_tools": {
      "command": "C:\\Program Files\\Java\\jdk-17\\bin\\java.exe",
      "args": [
        "-Dfile.encoding=UTF-8",
        "-Dstdout.encoding=UTF-8",
        "-Dstderr.encoding=UTF-8",
        "-Dsun.stdout.encoding=UTF-8",
        "-Dsun.stderr.encoding=UTF-8",
        "-Duser.timezone=Asia/Shanghai",
        "-jar",
        "D:\\My_play\\业务本体mcp研究\\onto\\app\\onto_mcp.jar"
      ],
      "env": {
        "T1_BASE": "http://127.0.0.1:7301",
        "T2_BASE": "http://127.0.0.1:7302",
        "T3_BASE": "http://127.0.0.1:7303",
        "MCP_QUERIES_DIR": "D:\\My_play\\业务本体mcp研究\\onto\\conf\\queries"
      }
    }
  }
}
```

- **启动命令**：`java -Dfile.encoding=UTF-8 -jar "D:\My_play\业务本体mcp研究\onto\app\onto_mcp.jar"`（推荐同时带上 `-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8`，Windows 下双保险）。
- 宿主若不支持 `env` 字段，可省略（默认值即 `http://127.0.0.1:7301/7302/7303` 与相对探测 `conf/queries`）；但建议显式配置 `MCP_QUERIES_DIR` 为绝对路径，避免宿主工作目录不确定导致资源读取失败。
- 若宿主以工作目录方式启动，工作目录可设为 `D:\My_play\业务本体mcp研究\onto`（`DbConfig`/资源探测的默认相对路径基于此）；命令行参数中的路径必须使用绝对路径并保持在 JSON 中双引号内（由宿主按数组传参，无需额外嵌套引号）。

### 3.2 手工启动验证（不经宿主）

```powershell
# 以管道喂入一行 initialize 请求（每行一条 JSON-RPC 消息）
'{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"probe","version":"0"}}}' |
  & "C:\Program Files\Java\jdk-17\bin\java.exe" -Dfile.encoding=UTF-8 -jar "D:\My_play\业务本体mcp研究\onto\app\onto_mcp.jar"
# 期望：stdout 返回一行 JSON-RPC 结果（protocolVersion=2024-11-05、serverInfo onto_tools 2.0.0），
#       stderr 打印 [mcp] started, t1=... t2=... t3=... tools=6 queries=...
```

### 3.3 环境变量

| 变量 | 默认值 | 说明 |
|---|---|---|
| `T1_BASE` | `http://127.0.0.1:7301` | onto_context 基址（`onto_context` 后端） |
| `T2_BASE` | `http://127.0.0.1:7302` | onto_instances 基址（`onto_instances` 后端） |
| `T3_BASE` | `http://127.0.0.1:7303` | onto_actions 基址（动作/卡片工具后端） |
| `MCP_QUERIES_DIR` | 依次探测 `onto/conf/queries`、`conf/queries`、`../conf/queries`、`../../conf/queries` | 资源模板所在目录；建议显式绝对路径 |

> 设计 §5.3 映射说明：旧栈 `T1_BASE`/`T2_BASE`/`T3_BASE` → 目标 `CD_BASE`/`IQ_BASE`/`AC_BASE`，端口 7301/7302/7303 不变；服务端实现以 `CD_PORT`/`IQ_PORT`/`AC_PORT` 及端点环境变量配置，MCP 宿主侧仍使用 `T1_BASE`/`T2_BASE`/`T3_BASE` 指向同端口。不要同时让宿主指向旧栈实现（见 §8）。

---

## 4. 协议与握手

- **传输**：stdio，UTF-8；消息以换行分隔；支持单请求对象与批量数组；通知（无 `id`）不应答；解析失败返回 `-32700`。
- **方法**：`initialize`、`notifications/initialized`、`ping`、`tools/list`、`tools/call`、`resources/list`、`resources/read`。
- **握手示例**：

请求：
```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"host","version":"1.0"}}}
```
响应（result 关键字段）：
```json
{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2024-11-05","capabilities":{"tools":{"listChanged":false},"resources":{"listChanged":false}},"serverInfo":{"name":"onto_tools","version":"2.0.0"},"instructions":"先读 resources/list 取发现模板：resources/read 读 onto://queries/actions 取动作清单模板…"}}
```

- `ping` 返回空结果 `{}`；`tools/list` 返回 6 工具；`resources/list` 返回 2 资源。
- `tools/call` 结构：`{"name":"<工具>","arguments":{...}}`；成功为 `result.content` 文本（JSON 字符串）；业务拒绝为 `result.isError=true` 且文本携带服务端 `code`。

---

## 5. 工具与资源清单

| 工具 | 必填参数 | 可选参数 | 后端 | 说明 |
|---|---|---|---|---|
| `onto_context` | `sparql` | `userId`、`sessionId`、`traceId` | 7301 `/onto/context` | 单条只读 SPARQL SELECT 查定义库（本体自身）；未写 LIMIT 由服务端补；**不强制**三要素，建议统一携带 |
| `onto_instances` | `sparql`、`operatorId`、`tokenJti`、`userId`、`sessionId`、`traceId` | — | 7302 `/onto/instances` | 查实例虚拟图；服务端按令牌解析角色并做本体准入；被拒也留痕并返回登记号 |
| `onto_actions` | `actionId`、`operatorId`、`tokenJti`、`params`、`userId`、`sessionId`、`traceId` | — | 7303 `/onto/actions/{A-nn}` | 发起动作（A-01..A-13）；参数齐全无需确认直接执行并回执；否则返回 `need_input` 卡片 |
| `onto_card_view` | `op`（`list` 或 `view`）、`userId`、`sessionId`、`traceId` | `operatorId`（list 必填）、`cardId`（view 必填）、`limit`（1–100，默认 20） | 7303 `/onto/cards*` | 只读查询开放卡片/单卡视图；不写数据；按三元组定位，**只返回签发时同一组三要素的卡片** |
| `onto_card_submit` | `actionId`、`cardId`、`operatorId`、`tokenJti`、`fields`、`userId`、`sessionId`、`traceId` | `fields._confirm=true`（确认卡） | 7303 卡片提交 | 回填/确认卡片；重跑参数与前置闸门，通过才执行外部调用 |
| `onto_card_cancel` | `actionId`、`cardId`、`operatorId`、`tokenJti`、`userId`、`sessionId`、`traceId` | `reason` | 7303 卡片取消 | 只撤卡，不写业务数据、不调外部；归属人可撤，幂等 |

**宿主三要素（强制，2026-12-23 起）**：`userId` / `sessionId` / `traceId` 是宿主带入的跟踪线索（用户 + 会话 + 会话下交易流水），在 `onto_instances`、`onto_actions`、`onto_card_view`、`onto_card_submit`、`onto_card_cancel` 的**顶层入参**（与 `sparql`/`params` 同级，不是 `params` 内部字段）中必填且非空：

- MCP 层：缺任一要素 → JSON-RPC 错误 `-32602`，消息形如 `missing argument(s) for onto_instances: userId, sessionId, traceId`；MCP 进程会把三者透传为 HTTP 头 `X-Onto-User-Id` / `X-Onto-Session-Id` / `X-Onto-Trace-Id` 给后端。
- 直连 HTTP（不经 MCP）：缺失 → `400 query_invalid`，detail `缺少宿主三要素（userId / sessionId / traceId）`。
- 卡片生命周期按三元组隔离：`onto_card_view` / `onto_card_submit` / `onto_card_cancel` 必须沿用 `onto_actions` **签发卡片时同一组** `userId/sessionId/traceId`，否则查不到卡（`card_not_found`）。`op=list` 只能恢复同一三元组下仍开放的卡片；换端/重启若换了 `sessionId` 或 `traceId`，旧卡不可见。
- `onto_context` 不强制三要素（声明为可选字段，便于宿主统一传递）。

资源（模板原文，`mimeType=application/sparql-query`）：

| URI | 文件 | 用途 |
|---|---|---|
| `onto://queries/actions` | `actions.rq` | 动作清单模板（编号/中文名/允许与禁止角色/参数族/前置形状/HITL 要求），作为 `onto_context` 的 `sparql` 执行 |
| `onto://queries/action-fields` | `action-fields.rq` | 字段规格模板；将 FILTER 中 `A-05` 替换为目标动作编号后作为 `onto_context` 的 `sparql` 执行 |

**推荐调用顺序**：`resources/list` → `resources/read(onto://queries/actions)` → `onto_context`（取动作与字段规格）→ `onto_instances`（查实例，带三要素）→ `onto_actions` 发起（带三要素）→ 若 `need_input`，将卡片交用户补入/确认后 `onto_card_submit`（**沿用同一组三要素**）；放弃则 `onto_card_cancel`；同一三元组下可用 `onto_card_view(op=list/view)` 恢复未完成交互（换了 `sessionId`/`traceId` 的旧卡不可见）。

---

## 6. 错误与诊断

### 6.1 协议层错误

| code | 场景 | 宿主侧建议 |
|---|---|---|
| `-32700` | JSON 解析失败 | 检查宿主发送的消息帧（必须单行 JSON，UTF-8） |
| `-32601` | 未知方法/未知工具 | 核对方法名与 6 个工具名 |
| `-32602` | 参数无效/缺参/非法 `op`/未知资源 URI | 按 `inputSchema` 补参；资源 URI 仅 2 个 |
| `-32603` | 服务内部异常 | 查看宿主捕获 stderr 的 `[mcp]` 日志 |

### 6.2 工具层错误（`result.isError=true`）

- 后端返回非 2xx 时透传后端错误码（如 `project_code_duplicate`、`param_invalid`、`guard_unmet`、`no_permission`、`card_consumed` 等），错误码语义见 `运行手册.md` §7；
- `service_unreachable`：后端不可达（7301/7302/7303 未启动，或 `T*_BASE` 配错）；
- `non_json`：后端返回非 JSON（通常为代理错误页/服务未就绪）。

### 6.3 宿主接入排查

| 现象 | 可能原因 | 处置 |
|---|---|---|
| 宿主显示 MCP 启动失败 | `command` 路径错误/未找到 java | 用绝对路径 `C:\Program Files\Java\jdk-17\bin\java.exe`，确认 `java -version` 可用 |
| 握手无响应 | 宿主使用了旧 Python 原型入口（已废弃） | 改为 Java 版命令 `java -Dfile.encoding=UTF-8 -jar "…\onto\app\onto_mcp.jar"` |
| 工具返回 `service_unreachable` | 后端服务未启动或 `T1_BASE/T2_BASE/T3_BASE` 配错 | 先运行 `healthcheck.ps1` 确认 7/7 UP；核对 env 端口 7301/7302/7303 |
| `resources/read` 失败/为空 | `MCP_QUERIES_DIR` 未指向含 `actions.rq`/`action-fields.rq` 的目录 | 设置 `MCP_QUERIES_DIR` 为 `onto\conf\queries` 绝对路径 |
| 中文乱码 | 未传 UTF-8 JVM 参数/宿主按 GBK 解码 | 保留 `-Dfile.encoding=UTF-8` 及 `stdout/stderr.encoding`；确认宿主按 UTF-8 读取 stdio |
| stdout 混入日志导致宿主解析失败 | 宿主把 stderr 合并进 stdout | 不要合并流；日志只读 stderr（`[mcp]` 前缀） |
| 工具返回 401/403 | `operatorId`/`tokenJti` 无效或角色无权限 | 核对令牌有效性/角色；详见 `运行手册.md` §7 |

---

## 7. 安全与权限

- **stdio 隔离**：MCP 不经网络监听、不暴露端口；仅宿主可启动进程。
- **身份不自报**：`operatorId`/`tokenJti` 由宿主调用参数传入，角色由后端按令牌在治理库解析（`t_user_token` 仅治理账号可见）；不得在宿主提示词或日志中泄露令牌。
- **口令零接触**：MCP 不读取数据库口令，`db.env`/`vkg.properties.local` 与宿主配置无关。
- **后端权威**：权限、闸门、审计均由后端落库；MCP 不缓存业务判定结果。
- **配置不含口令**：宿主配置仅含 Java 路径、jar 路径、三个本机基址与模板目录。

---

## 8. 旧入口替换与回退口径

### 8.1 旧入口废弃

- 旧版 Python 原型入口（`graphdb/mcp_server.py`）**已废弃**，不得再作为宿主 `command` 配置；原宿主配置中的旧入口命令须整体替换为本说明 §3.1 的 Java 命令（本手册不复述旧命令）。
- 新版入口统一为：`java -Dfile.encoding=UTF-8 -jar "D:\My_play\业务本体mcp研究\onto\app\onto_mcp.jar"`，协议与工具契约与金标准 `svc-mcp-handshake.json` 逐字段一致（6 工具 2 资源）。

### 8.2 切换操作

1. 在宿主中停止旧的 MCP 会话/进程；
2. 将宿主配置中该 server 条目的 `command/args/env` 替换为 §3.1 内容（保留或重建 server 名称键，如 `onto_tools`）；
3. 重启宿主（或重载 MCP 配置）；
4. 握手验证：`initialize` 协议版本与 `serverInfo` → `tools/list`（6）→ `resources/list`（2）→ `resources/read` 两模板 → `ping`；
5. 业务冒烟：`onto_context`（定义库查询）、`onto_instances`（带有效 `operatorId`/`tokenJti` **及三要素** `userId`/`sessionId`/`traceId`）、`onto_card_view(op=list)`（同样带三要素）；
6. 确认宿主日志无 `[mcp]` 异常、stdout 仅协议帧。

### 8.3 回退口径

- **触发**：Java 版 MCP 或其后端（7301/7302/7303）不可用、握手失败或工具调用持续异常，且无法在窗口内修复。
- **原则**：MCP 是薄适配，**必须与后端栈整体切换**；禁止让旧 MCP 入口混连新后端或让新 MCP 连旧后端（环境变量/端口相同但实现不同，混绑会产生契约偏差）。
- **步骤**（与 `运行手册.md` §9 整体回退同步，总窗口 ≤30 分钟）：
  1. 停新栈 MCP 宿主会话与业务服务；
  2. 按切换前备份恢复宿主配置（旧栈入口及其后端配置），旧栈只读窗口内保留的旧栈服务重新开放写入口；
  3. 按 `t_query_log.seq` 升序原文回灌切换窗口新增数据（不重算哈希；旧栈口径；现行 `onto` 只有 `t_audit_log`，回灌走 `sp_event_append`）；
  4. 启动旧栈服务与旧 MCP 入口，执行握手与冒烟；
  5. 核对数据不丢（行数、审计链 `bad_rowhash=0`、`chain_broken=0`）并归档 `docs/migration/演练记录.md` 与 `onto/backup/rollback/`。
- **回退验证**：旧栈 `initialize` 握手成功、6 工具可列、`onto_context` 冒烟返回 `isError=false`；业务数据行数与切换前基线一致。本手册不复述旧入口命令，回退按切换包中的旧栈配置备份执行。

---

## 9. 快速验证 Payload

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"probe","version":"0"}}}
{"jsonrpc":"2.0","method":"notifications/initialized"}
{"jsonrpc":"2.0","id":2,"method":"tools/list"}
{"jsonrpc":"2.0","id":3,"method":"resources/list"}
{"jsonrpc":"2.0","id":4,"method":"resources/read","params":{"uri":"onto://queries/actions"}}
{"jsonrpc":"2.0","id":5,"method":"ping"}
```

`onto_context` 调用示例（将上一步 `resources/read` 返回的 SPARQL 原文填入 `sparql`）：

```json
{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"onto_context","arguments":{"sparql":"SELECT ?s WHERE { ?s ?p ?o } LIMIT 1"}}}
```

`onto_instances` 调用示例（带宿主三要素；`onto_actions` / `onto_card_*` 同理）：

```json
{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"onto_instances","arguments":{"sparql":"PREFIX pm: <http://example.org/pmg#> SELECT ?id WHERE { ?p a pm:Project ; pm:serialId ?id } LIMIT 1","operatorId":"fzr01","tokenJti":"jti-fzr01-test","userId":"fzr01","sessionId":"sess-001","traceId":"0123456789abcdef0123456789abcdef"}}}
```

---

## 10. 版本与文件

| 文件 | 说明 |
|---|---|
| `onto/app/onto_mcp.jar` | MCP stdio 服务（构建产物，不入库；6 工具 2 资源，主类 `org.onto.mcp.McpServerApplication`） |
| `onto/conf/queries/actions.rq`、`action-fields.rq` | 资源模板（入库） |
| `onto/docs/MCP宿主配置说明.md` | 本文件 |

MCP 版本：`onto_tools 2.0.0`；支持的协议版本：`2024-11-05`（默认回退）、`2025-03-26`。

---

## 11. 最新打包与宿主注册记录（2026-12-20 22:24–22:30）

| 项 | 内容 |
|---|---|
| 构建 | `mvn -B -f onto/platform/pom.xml -pl onto_mcp -am clean package` → BUILD SUCCESS（14.6 s）；单测 14/14：`IdentityResolverTest` 4、`SparqlHttpClientTest` 6、`McpServerTest` 4（与金标准 `svc-mcp-handshake.json` 逐字段一致） |
| 产物 | `onto/platform/onto_mcp/target/onto_mcp-1.0.0.jar`（shade，Main-Class `org.onto.mcp.McpServerApplication`）→ 拷入 `onto/app/onto_mcp.jar`；7,707,000 B；SHA-256 `c1fa676170928ffbd5ca88fedf8b9758f2be4f8c7776f54fc595529457c131a2`（同目录 `onto_mcp.jar.sha256`） |
| 宿主注册 | `~/.workbuddy/mcp.json` → `mcpServers.onto_tools`：`type=stdio`、`command=C:\Program Files\Java\jdk-17\bin\java.exe`、8 个 JVM 参数（UTF-8×4 + timezone + `-jar` + jar 路径）、`env` = `T1_BASE/T2_BASE/T3_BASE` + `MCP_QUERIES_DIR`；`x-workbuddy.displayName/description` 同步为本版能力与触发词；修改前备份 `~/.workbuddy/mcp.json.bak-20261220-2228` |
| 手工信任（必须） | 自定义连接器不会自动启用：WorkBuddy → 右上角「连接器管理」→「自定义连接器」→ 找到 `onto_tools` → 点击「信任」；条目变绿并显示 6 个工具后，在**新对话**中验证（工具清单在会话启动时加载） |
| 实测（手工探针） | `initialize(2025-03-26)` → 协议回显、serverInfo `onto_tools 2.0.0`、capabilities `tools/resources listChanged=false`、`instructions` 252 字符；`tools/list` 6 个；`resources/list` 2 个；`resources/read` 两模板 1717 / 1581 字符；`ping` 返回 `{}`；`onto_context`（定义库 1 行 11 ms）、`onto_instances`（3 行 337 ms，regNo `BC283FCFD3AD4EAAB994FF525F`）、`onto_card_view(op=list)` 均 `isError=false`；stdout 仅 JSON-RPC 帧，日志仅 stderr `[mcp]` |
| 实测（技能冒烟） | `python "%USERPROFILE%\.workbuddy\skills\onto-mcp-guide\scripts\smoke.py"` → 7/7 PASS（S1–S7；脚本已从旧技能迁入 `onto-mcp-guide/scripts/smoke.py`） |
| 后端前提 | 宿主调用工具时 7301/7302/7303 必须在线（当前 Console 回退模式进程随会话回收，掉线时工具返回 `service_unreachable` 并带 `hint`；请管理员执行 `install-services.ps1` 安装 WinSW 服务后常驻） |
| 引导技能 | 用户级薄技能 `~/.workbuddy/skills/onto-mcp-guide/`（`SKILL.md` + `references/query-templates.md` + `scripts/smoke.py`）：只放路由与纪律（发现顺序、身份、卡片循环、拒因速查），动作/字段仍取 MCP 资源模板与定义库。旧技能 `pmg-ontology-guide`（用户级与项目级）已于 2026-12-20 22:42 删除，其参考模板与冒烟脚本迁入本技能；`settings.json` 的失效 `skillOverrides` 项已清理；备份见 `onto/backup/skills/pmg-ontology-guide-20261220-2242/` |

> **N3 更新（2026-12-23）**：按 `变更-N3-标识命名统一为下划线.md`，jar 名统一为 `onto_mcp.jar`（模块 `onto_mcp`），`~/.workbuddy/mcp.json` 路径已同步；重新打包产物 7,707,175 B、SHA-256 `9388c9d58a319459ea803e94560fed6aa3f394b85647519897546024964b294b`，MCP 握手 `onto_tools 2.0.0` / 6 工具验证通过。上表其余字段为 2026-12-20 当时记录。

> **宿主三要素补丁（2026-12-23 16:49）**：`ToolCatalog` 的 6 个 `inputSchema` 补齐 `userId`/`sessionId`/`traceId`（5 个需三要素的工具列为 `required`，`onto_context` 为可选），`McpProtocol` 在无三要素时清理 ThreadLocal；`initialize.instructions` 与金标准 `docs/migration/baseline/svc-mcp-handshake.json` 同步更新。重新打包 `onto_mcp.jar`：7,714,205 B、SHA-256 `2296fac422d9c30472cbead602a0af0be4209102d9cf46bd63fe4f56402f1332`（见 `onto/app/onto_mcp.jar.sha256`）；单测 14/14 通过；探针：缺三要素 → `-32602 missing argument(s) ... userId, sessionId, traceId`，带三要素 → `onto_instances` / `onto_card_view` 正常。**宿主旧会话缓存的是旧 `inputSchema`，需重载 MCP 连接（连接器管理重新信任或新开会话）后生效。** 此补丁对应 `操作本体详细设计.html` 的宿主契约（三要素在 MCP 工具入参、HTTP 头与连接器回调统一透传、强制非空）。
