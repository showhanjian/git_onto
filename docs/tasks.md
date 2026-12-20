# 操作本体 MCP Server 原型（项目管理）任务清单（tasks）

> **文档状态说明（2026-12-20）**：本文是 **Phase-1 原型（Python + GraphDB）** 的任务清单，保留作历史依据。当前迁移工程的实施任务见 `../onto/docs/migration/tasks.md`，现状源码级详细设计见 `../onto/docs/技术设计-业务本体平台详细设计.html`。

> 排序：基线 → 两个读服务（可并行）→ 统一工具面 → 演示 → 回归收口。
> 一次只做一个任务；完成标准须可命令验证，未通过不得进入下一任务。
> 覆盖 proposal 的 F1–F8 与验收 A1–A10。

## T0 Git 基线与忽略规则

- 优先级：P0
- 前置依赖：无
- 涉及文件/模块：`.gitignore`（新建）、`graphdb/`（现有代码入库）、`docs/proposal.md`、`docs/design.md`、`docs/_plain.txt`（删除）
- 具体工作内容：
  1. 新建 `.gitignore`，排除运行数据与缓存：`graphdb/data*/`、`graphdb/*.jar`、`graphdb/**/run.log`、`__pycache__/`、`*.pyc`、`.sheet-materials/`、`docs/_plain.txt`、`docs/_build/`
  2. 提交现有 `graphdb/` 代码与测试（约 13 个 py + 3 份 sql + binding + obda + queries），不含数据目录与 jar
  3. 提交 `docs/proposal.md`、`docs/design.md`；删除临时抽取文件 `docs/_plain.txt`
- 完成标准：
  - `git status --short` 无输出（工作区干净）
  - `git ls-files graphdb | wc -l` ≥ 20，且 `git ls-files graphdb | grep -c "data"` 为 0
  - `git ls-files | grep -c "\.jar$"` 为 0
- 验证方式：依次执行上述三条命令
- 是否可并行：否（后续所有任务的提交基线）
- 状态：已完成（`c33c51c`）

## T1 T1 语义供给服务（:7301）

- 优先级：P0
- 前置依赖：T0
- 涉及文件/模块：新增 `graphdb/t1/t1_service.py`、`graphdb/t1/test_t1_service.py`
- 具体工作内容：
  1. 单端点 `POST /context`：入参 `{sparql}`，校验「单条、只读」，转发 GraphDB `pmg-def`，返回 `{bindings, rowCount, elapsedMs}`
  2. `GET /health`：返回服务名、定义库版本（缺元数据时以版本信息兜底并标注）、可达性
  3. 错误分类：空语句 → 400 `query_empty`；非 SELECT → 400 `query_not_select`；多条语句 → 400 `query_not_single`；通过本地校验但库判语法错 → 400 `query_invalid`（带 `upstreamStatus`）；空结果 → 200 空集；超时 → 504 `timeout`；定义库不可达 → 503 `dependency_unavailable`
  4. 日志走 stderr，不开端口日志；仅绑 `127.0.0.1`
  5. 写 6 条用例：健康 / 单条只读查询有结果 / 空结果 / 非 SELECT / 多条语句 / 不可达（停用地址注入）
- 完成标准：
  - `python graphdb/t1/test_t1_service.py` 输出 6 PASS / 0 FAIL
  - 用「签约流程」查询返回 ≥ 1 行且结果含 `A-0` 前缀的动作标识
  - 非 SELECT 与多条语句分别返回上述两个错误码，状态码 400
  - 分句不误判：三元组谓宾的 `;`、字面量内的 `;`、IRI 内的 `#`/`;` 均不得被判为多条语句（T1.5 内含正向对照）
- 验证方式：`python graphdb/t1/t1_service.py` 起服务后跑 `python graphdb/t1/test_t1_service.py`；`curl -s :7301/health`
- 是否可并行：是（与 T2 并行）
- 状态：已完成（提交见下）

## T2 T2 实例查询服务（:7302）

- 优先级：P0
- 前置依赖：T0
- 涉及文件/模块：新增 `graphdb/t2/t2_service.py`、`graphdb/t2/test_t2_service.py`；复用/参考 `graphdb/t2/t2_gate.py`（保留不动作对照）
- 具体工作内容：
  1. 端点 `POST /instances`：入参 `{sparql, operatorId, tokenJti?}`；链路固定为 角色准入（G1）→ 语句安全闸门（G2）→ 执行 → 审计跟踪
  2. 角色只由 `operatorId + tokenJti` 经 `graphdb/common/identity.py` 解析取得，请求体不接受 roles
  3. 语句安全闸门（G2）：仅单条 SELECT、禁写关键字、未写上限自动补 200
  4. 返回 `{regNo, rows, rowCount, elapsedMs}`；拒绝时返回 `regNo`（登记已发生）
  5. 错误：`unauthorized` 401、`no_permission` 403（角色不在本体 A-14 permission）、`query_not_select` 400、`rewrite_unavailable` 502、`timeout` 504、`dependency_unavailable` 503
  6. 写 7 条用例：健康 / 授权角色有结果且带登记号 / 无权角色 403 且审计行 +1 / 写语句 400 / 无上限自动补 / 不可下推构造 502 / 不可达 503
- 完成标准：
  - `python graphdb/t2/test_t2_service.py` 输出 7 PASS / 0 FAIL
  - 403 用例前后 `审计跟踪` 计数 +1（拒绝也留痕）
  - 结果集不写库：用例执行后 `result` 事件的 payload 中不含任何结果行数据（只有行数与摘要）
- 验证方式：`python graphdb/t2/t2_service.py` 起服务后跑上述脚本；比对留痕表计数
- 是否可并行：是（与 T1 并行）
- 状态：已完成（角色准入改为本体 A-14 permission；`03-identity-align.sql` + `04-identities-demo.sql` 对齐角色与演示身份）

## T3 统一 MCP Server（6 个工具 + 2 个发现资源；HITL 读合并 + 写分离）

- 优先级：P0
- 前置依赖：T1、T2（服务可启动）；T3 受控行动与外部四服务可启动
- 涉及文件/模块：`graphdb/mcp_server.py`（由 `graphdb/t3/mcp_server.py` 升位并扩展）、`graphdb/t3/mcp_server.py`（保留为薄转发或删除其一，二者不留双份实现）
- 具体工作内容：
  1. 工具清单 6 个：`pmg_context`（新）、`pmg_instances`（新）、`pmg_act`、`pmg_cards`、`pmg_card_submit`、`pmg_card_cancel`；原 `pmg_actions` 已取消，发现改由 2 个资源承担：`pmg://queries/actions`、`pmg://queries/action-fields`（resources/list + read 取模板，经 `pmg_context` 执行）。HITL 四卡片工具收敛为「读合并 + 写分离」：两个只读工具（`pmg_cards_open` / `pmg_card_view`）合并为 `pmg_cards`（`op=list|view` 判别，条件必填在工具层校验），两个写工具（submit / cancel）因互斥语义与精确 required 保持独立
  2. `pmg_context` → T1 `POST /context`；`pmg_instances` → T2 `POST /instances`；其余 4 个转发 T3，身份参数一律 `operatorId + tokenJti`（已随统一身份改造）
  3. HTTP 状态映射：4xx/5xx → `isError:true` 且保留 `code`；未知工具 → -32601；参数缺失 → -32602
  4. 协议只走 stdout、日志只走 stderr；stdio 单客户端，不做多连接共享
  5. 工具描述仍由本体标签与参数族生成，不写死参数说明
- 完成标准：
  - `tools/list` 恰好返回 6 个工具，名称与上述完全一致；`resources/list` 返回 2 个发现模板
  - 6 个工具各 `tools/call` 一次，均返回非协议错误（业务拒绝允许，协议错误不允许）；其中卡片提交 / 取消需先用「只传项目与阶段」的动作调用造出一张卡，再对该卡提交与取消
  - 用受禁角色的令牌调该动作 → `isError:true`、`code=prohibition`（判定仍在受控行动；角色由 `tokenJti` 解析，不接受请求体自报）
  - stdout 只含 JSON-RPC 帧：`python graphdb/mcp_server.py < requests.jsonl | python -c "import sys,json;[json.loads(l) for l in sys.stdin if l.strip()]"` 无异常
- 验证方式：`python graphdb/test_mcp_unified.py`（15 项，含协议错误与 stdout 纯净）；L5 的 H5.1-H5.8 同步改为对统一入口验证
- 是否可并行：否
- 状态：已完成（`graphdb/mcp_server.py` 为唯一实现，`t3/mcp_server.py` 已删除；`python graphdb/test_mcp_unified.py` → 15 PASS / 0 FAIL，L5 → 27 PASS / 0 FAIL）

## T4 一条链演示脚本

- 优先级：P0
- 前置依赖：T3
- 涉及文件/模块：新增 `graphdb/demo/demo_all.py`
- 具体工作内容：
  1. 经 MCP 或 HTTP 依次驱动四阶段：签约登记 → 首付（先只传项目与阶段，走卡片补入）→ 验收完成 → 尾款
  2. 每步打印：工具名、入参摘要、结果（回执号 / 外部状态 / 本体状态）或拒绝原因
  3. 自动挑选可用项目（已签约未首付）；挑不到时提示执行重置命令，不静默失败
  4. 末尾打印事件分布与留痕回查方式（`traceId` / `cardId`）
  5. 不写任何断言替代测试，仅作演示
- 完成标准：
  - 一条命令跑完，退出码 0
  - 四步均返回回执号，且本体状态依次为 已签约 → 首付已付 → 验收通过 → 尾款已付
  - 过程中至少出现 1 次 `need_input` 卡片并被成功回填
  - 连续执行两次均成功（第二次自动换项目或重置后成功）
- 验证方式：`python graphdb/demo/demo_all.py`；重复执行一次
- 是否可并行：否
- 状态：已完成。实测连续两次分别推进 260385-18 / 260385-19，四阶段状态均 `signed → first-paid → accept-passed → final-paid` 一致；`--reset` 可把一条已走完的链路退回起点（220385-24045 重置后从 A-05 出卡补入一路走完）。
  - 实现补充（与任务卡的差异，已与 design 口径一致）：外部四服务是桩，只回权威状态、不写事实库，脚本按回执 `ontoState` 显式「同步事实库 + 推进里程碑」并打印；否则下一段形状判定看不到上一段结果。

## T5 回归收口与验收记录

- 优先级：P0
- 前置依赖：T1–T4
- 涉及文件/模块：新增 `docs/验收记录-原型-v1.md`；按需修正 `docs/design.md`
- 具体工作内容：
  1. 按层序执行既有用例：T3 五层（112）→ 外部服务（17）→ T2 PoC（15）→ 新增 T1（6）与 T2 服务（7）
  2. 逐条核对 proposal 验收 A1–A10，记录命令与结果
  3. 记录已知缺口：身份两套口径、无推送、路由在配置、无 manifest、无哈希链、A-14 未纳入动力层（A-15～A-17 已从本体移除）
  4. 设计与实现不一致处，先改 `design.md` 再改代码
- 完成标准：
  - 全部用例 PASS / FAIL 汇总为 0 FAIL，总数 ≥ 172（112 + 17 + 15 + 6 + 7 + 统一工具层 15）
  - `docs/验收记录-原型-v1.md` 含 A1–A10 逐项结论与命令
  - 缺口清单与 proposal 第 10 节一致，无新增范围
- 验证方式：按记录中的命令重跑一遍
- 是否可并行：否（收口任务）
- 状态：已完成。回归 **172 项 0 失败**（T1 6 + T2 7 + 统一工具层 15 + T3 112 + 外部 17 + PoC 15）；`docs/验收记录-原型-v1.md` 含 A1–A10 逐项结论与命令；A10（换 ttl 重导入）为结构性满足、未实测。PoC C3/C9 按身份统一口径调整（出纳已并入 role-C；审计员角色下线），已在记录 §5 说明。

## 变更任务：项目身份模型（内部序号 + 可空编号）

- 日期：2026-12-15
- 背景：`projectCode` 是业务编号（登记/变更可空，签约完成必须确认），项目名称支持中文，另需内部序号作稳定唯一身份。
- 涉及文件：`graphdb/sql/01-schema.sql`、`graphdb/sql/04-project-identity.sql`（新增）、`graphdb/t3/sql/{01-ext-fact,02-action-log}.sql`、`ontology/generate_v4.py`、`graphdb/import/{vkg.obda,pmg-ontology-v4.ttl,vkg-onto.ttl}`、`graphdb/t3/{api.py,gate.py,spec.py,ext_services.py,binding.json}`、测试与演示脚本、相关文档。
- 具体工作内容：
  1. DB 迁移：`t_project.id BIGINT UNSIGNED AUTO_INCREMENT` 主键；`project_code` 改可空 + 唯一键 `uk_project_code`；`project_name` 必填 UTF8；`t_event/t_voucher/t_ext_fact/t_action_log` 改按 `project_id` 关联（`t_ext_fact` 主键 `(domain, project_id)`，`project_code` 可空快照；`t_action_log.project_id` 可空）。
  2. 本体：新增 `pm:serialId`（`xsd:integer`，`skos:notation "t_project.id"`）；实例 IRI 改 `:project/{id}`；`projectCode` 可空、`projectName` 支持中文；新增形状 `shape-sign-code-required`（已签约缺编号即违反）；A-01 独立参数族 `pm:params-sign-register`；属性 36 / 形状 23 / 参数族 8，重导 pmg-def。
  3. OBDA：`project-attributes` 以 `:project/{id}` 输出 `serialId`；`projectCode` 拆为独立 mapping `project-code`（`WHERE project_code IS NOT NULL`）；三条关联映射改 `project_id`，重导 pmg-vkg。
  4. T3：`required_extra` 加 `sign-register` 与 `A-04: projectCode`；A-01 受理即建档并回写内部序号，卡片提交时若无序号再建档；`projectId` 仅认内部序号（非数字 400 `param_invalid`）；转发路径占位 `{id}`，body 带 `projectName/projectCode`。
  5. 外部桩：路由键改 `projectId`（`^\d{1,20}$` 校验）；`projectName` 支持中文 1..256；`projectCode` 可空、非空按 ASCII 编号校验；合同 confirm 必须确认非空 `projectCode`；回执含 `projectId`、`projectCode` 快照。
- 完成标准与实测：
  - 迁移实跑通过：`t_project` 49 行（id 1..49）、`t_ext_fact` 163 行、`t_action_log` 保留。
  - 本体/映射重启验证：`:project/1 id=1 code=220385-24045 name=云平台技术支持服务项目2024年`，49 Project / 49 projectCode。
  - 全量回归 **172 项 0 失败**（T1 6 / T2 7 / 统一工具层 15 / L1 17 / L2 32 / L3 10 / L4 26 / L5 27 / 外部 17 / PoC 15）；T4 演示 `demo_all.py` 跑通至尾款已付（内部序号 33，编号 260385-20）。
- 状态：已完成
