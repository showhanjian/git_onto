# 操作本体运行栈迁移（Fuseki + Ontop + JDK 17 + 全 Java）需求说明（proposal）

> 本文回答「做什么、为什么、范围与验收标准」，不写技术实现。技术选型、接口契约与配置冻结见 `design.md`。
> 依据：`docs/design/迁移实施方案_Jena_Fuseki_Ontop_Java17_Windows.html`（编制 2026-12-19）；原型规范 `docs/design/phase1/proposal.md` / `design.md` / `tasks.md` 保持不动。
> 变更包位置：`D:\My_play\业务本体mcp研究\onto\docs\migration\`（SDD 变更包，与原型文档并存）。

## 1. 项目背景

现网原型已跑通「一份本体 → 一个 MCP Server → 三个能力引擎」主干：GraphDB 10.8.0 承载定义库 `pmg-def` 与内置 Ontop 5.1.0 虚拟图 `pmg-vkg`，MariaDB 11.8（Docker 容器 `pmg-mysql`）分置 `pmg` / `pmg_gov` / `pmg_audit` 三库，运行期服务为 Python 5 组；验收基线 **172 项 0 失败**，业务阶段 `ms-sign → ms-first → ms-accept → ms-final` 全链可跑。

现需在新约束下整体迁移。四项约束叠加后收敛到同一目标：承载层由 GraphDB 换为 Fuseki（TDB2）+ Ontop；业务数据库沿用现有容器 `pmg-mysql`、不新建本机 MySQL，并在容器内集中为单库 `onto`；运行期服务全部改写为 Java 17；部署根落在含中文的工作区路径 `D:\My_play\业务本体mcp研究\onto\`。语义规则、接口契约、错误码语义与 172 项验收基线保持不动——这是一次**换运行栈、不换业务语义**的迁移。

## 2. 要解决的问题

1. **承载层锁定**：GraphDB 商业授权与版本约束使目标环境不可持续；JDK 17 下 Jena 6.x 不可用，须落在 Jena 5.x 末版。
2. **数据库形态不统一**：三库分置 + 库级 `GRANT` 兼作权限边界；合库后库级授权会把治理/审计表暴露给只读账号，须以表级授权补偿。
3. **运行期语言不一致**：Python 服务栈不满足「所有程序用 Java」约束，且与 Fuseki/Ontop 的 JVM 运维形态割裂。
4. **中文路径与编码风险**：部署根含中文，Java 17 在 Windows 默认 GBK，全链路 UTF-8 不做就有乱码与路径失败风险。
5. **交接可追溯性不足**：现网基线、版本、接口契约、用例清单在方案编制时均未冻结，实施组无法直接开工（方案 §10.2 的 6 项 P0 缺口）。

## 3. 目标用户

- **实施组/开发调试组**：按本变更包与 `tasks.md` 逐任务实施、验收、提交。
- **宿主 Agent（MCP 客户端）**：通过 stdio 使用 MCP_Server 暴露的 6 工具 2 资源；迁移后接口形态不变，宿主侧仅改启动命令。
- **运维/测试**：按 `design.md` 的授权矩阵、脚本与回归基线做部署、健康检查、备份回退与验收。

## 4. 核心目标

| # | 目标 | 可衡量判据 |
|---|---|---|
| G1 | 图运行层替换 | Fuseki 5.6.0 装载 `pmg-ontology-v4.ttl` 三元组数与 **1516** 基线一致（S0 实测；方案原载 1557 作废）或差异可解释；Ontop 5.1.0 连 `onto` 查询入口可用 |
| G2 | 单库集中且权限不弱化 | `onto` 内 13 表 + 1 视图 + 2 过程 + 2 触发器齐备；`SHOW GRANTS` 无 `ON onto.*`/`ALL`/DDL；负向查询返回 1142 |
| G3 | 运行期全 Java | 5 个运行期服务 + Admin_CLI 产出 fat jar；各 `/health` 200；宿主 MCP 6 工具 2 资源可用 |
| G4 | 语义与行为等价 | 172 项 1:1 迁为 JUnit 5 且 0 失败；新旧栈差分无未解释差异；故障注入错误码全部归位 |
| G5 | Windows 可运维 | 中文路径冒烟通过；目标机重启后常驻服务自恢复；回退演练 30 分钟内可切回旧栈且数据不丢 |

## 5. MVP 功能范围（需求条目 M1–M8）

> 每条「必须做」可验证；范围取舍已确认为**全量重写**（约 33.5 人日，S0–S5 六阶段）。

| 编号 | 需求（必须做） | 验收要点 |
|---|---|---|
| M1 | 冻结现网基线：172 项用例清单、关键查询金标准结果、本体/DDL/映射/binding 哈希清单、版本与命名清单 | 同一查询两次抓取一致；命名清单无遗漏；详见 P0-1/P0-2 |
| M2 | 建立 `onto-platform` Maven 多模块骨架（父 POM + 8 模块：common + 6 服务 + tests），可编译 | `mvn -q package` 成功 |
| M3 | 沿用容器 `pmg-mysql`，容器内建单库 `onto` 集中 13 表 + 视图 + 过程 + 触发器；跨库引用改同库；建 `onto_*` 四账号表级授权 | 表数/行数对齐；C7/C8 自校验通过；授权矩阵符合 §7 负向用例 |
| M4 | 历史审计链与动作日志**延续**至 `onto`：按 LONGTEXT 原文迁移，以旧 `t_audit_head.last_seq/last_hash` 作链头种子 | C8 哈希链自校验通过；抽样逐字段一致 |
| M5 | 图运行层落地：Fuseki 5.6.0 建 `onto-def` TDB2 数据集并装载本体；Ontop 5.1.0 接 `onto` | 三元组数比对；def/vkg 查询差分 = 0 或逐条有书面解释；`NOT EXISTS`/`SERVICE` 行为与现网一致 |
| M6 | 运行期 5 服务 + Admin_CLI 全量改写为 Java 17（Spring Boot 3.3.x），接口路径/JSON 字段/错误码语义不变 | 6 个 fat jar；各 `/health` 200；每模块响应级对比通过 |
| M7 | 172 项用例 1:1 迁为 JUnit 5（6/7/15/17/112/15），连接真实 Fuseki/Ontop/MariaDB；差分回归；故障注入；E2E 与 MCP 宿主联调 | JUnit 172/172、0 失败；报告输出端点 health 指纹；桩仅用于负向用例 |
| M8 | Windows 服务化与切换：WinSW 服务定义与启动顺序、PowerShell 起停/健康/备份/重载脚本、部署与运行手册、中文路径冒烟、切换与回退演练各一次 | 重启后全链路自恢复；回退 30 分钟内完成且不丢数据 |

## 6. 用户操作流程（迁移实施路径）

1. 实施组按 `tasks.md` 顺序取任务；每任务先声明编号，完成后自检、汇报、单独提交。
2. S0：抓取现网金标准、冻结版本与命名清单、建工程骨架 → 产出基线包。
3. S1：核对容器与 3306 发布 → 建单库 `onto` 与表级授权 → 合并 DDL 初始化 → 迁历史数据并自校验 → 改 `vkg.properties`。
4. S2：装 Fuseki/Ontop → 装载本体 → 跑查询语料差分 → 定推理策略与标签索引规格。
5. S3：`common` 先行，依次重写 Context_Discover / Instances_Query / Ext_Services / Action_Control / MCP_Server / Admin_CLI，每模块对旧栈做响应级对比。
6. S4：JUnit 迁移与全量回归、差分、故障注入、E2E、宿主联调。
7. S5：WinSW 服务化、脚本、手册、中文路径冒烟、切换与回退演练。
8. 每阶段出口判据通过后进入下一阶段；任一闸门功能性回归即按回退预案切回旧栈。

## 7. 输入和输出

- **输入**：`graphdb/` 运行代码与测试、`ontology/pmg-ontology-v4.ttl`、`graphdb/import/vkg.obda` 与 `vkg.properties`、`t3/binding.json`、三库 DDL 与过程/触发器、方案 HTML、原型验收记录。
- **输出**：`onto/` 下 9 个一级目录（platform/runtime/app/conf/data/db/scripts/backup/docs 及本变更包）；6 个 fat jar；外置配置；DDL/seed 脚本；PowerShell 脚本集；JUnit 套件与回归报告；交接手册与演练记录。

## 8. 异常场景（需求边界）

| 场景 | 期望处理 |
|---|---|
| 推理语义差异（无推理 vs owl2-rl）导致类型断言缺失 | 先做无推理装载与差分；若确认依赖 domain/range，按「优先物化闭包、RDFS 次选」处置并书面记录 |
| Ontop 对 `FILTER NOT EXISTS` / `SERVICE` 不支持 | 保留 `rewrite_not_exists` 改写；负向用例仍归 502，不得误判为 500 |
| 上游端点不可达 / 超时 / 不支持构造 | 统一映射为 503 / 504 / 502，逐条命中既有错误码，不得裸 500 |
| 并发双击同一卡 | 依赖 `UNIQUE(card_id,event_type)` 的 1062，仅一方成功 |
| 审计表被直接 UPDATE/DELETE、锚点被应用伪造 | 触发器 45000 拒改；`sp_audit_anchor` 不授应用账号，仅运维 root 执行 |
| 中文路径下 JDK/Fuseki/Ontop/WinSW/MCP 失败 | 按 R5 处置：UTF-8 with BOM、路径双引号、`-Dfile.encoding=UTF-8`；仍失败改用 8.3 短路径或 ASCII 别名目录 |
| 测试端点不可达时旧栈测试自动拉起桩 | Java 测试必须连接真实端点；桩仅限负向用例且范围限于该用例；报告输出 health 指纹 |
| 历史数据规模大、切换窗口不足 | 短停写窗口 + 全量逻辑备份；按 `seq` 升序、原 `created_at` 与原文回灌，禁止重算哈希 |
| 容器 3306 未发布到 127.0.0.1（实测已发布） | 以原镜像/卷重建并加 `-p 127.0.0.1:3306:3306`，数据卷不变 |
| 差分出现字段级不一致 | 定位到具体改造点并修复或书面解释；不得跳过 |
| 写状态端点响应含 UUID/TTL 时间戳（执行动作/卡片提交取消/authcodes） | 不做逐字段差分；改验契约与不变量：错误码、状态机迁移、字段集、幂等语义、审计链落库结果（Phase 2 定稿） |
| 变更包落点含中文路径（工作区 `onto/`）违反 ASCII-only 约束 | JVM 加 `-Dfile.encoding=UTF-8`、脚本 UTF-8 with BOM、路径双引号；仍失败改用 8.3 短路径或 ASCII 别名目录（Phase 2 定稿） |

## 9. 非功能需求

- **约束**：JDK 17（Jena 5.x 末版 Fuseki 5.6.0 + Ontop 5.1.0）；业务数据库沿用 MariaDB 11.8 容器 `pmg-mysql`；Windows；运行期全 Java；部署根 `D:\My_play\业务本体mcp研究\onto\`。
- **编码**：JVM 统一 `-Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai`；MCP stdio 显式 UTF-8 字节流；脚本 UTF-8 with BOM。
- **安全**：所有服务只绑 `127.0.0.1`；表级授权、禁止库级授权；口令不写死，首次安装生成并写入服务环境变量/凭据管理，root 仅用于初始化。
- **兼容性**：接口路径、JSON 字段、错误码语义、本体词表 `pmg:` 与文件名 `pmg-ontology-v4.ttl` 不变。
- **可追溯**：每任务独立提交；报告含版本指纹与端点 health 指纹。
- **资源**：目标机 4 核 8 GB；Fuseki/Ontop 512M–1G，业务服务 256–512M。

## 10. 明确不做的事情

1. 不新建本机 MySQL 实例；不升级 `pmg-mysql` 镜像；不评估 Jena 6.x / Java 21。
2. 不改写原型 `docs/` 下的 SDD 文档；本变更包独立存放于 `onto/docs/migration/`。
3. 不重写 `demo_all.py` / `agent_t1_probe.py` / ETL：以 JUnit E2E、探针单测、SQL 脚本替代。
4. 不改本体词表 `pmg:`、不改 `pmg-ontology-v4.ttl` 语义、不改业务动作/规则/状态机；不换用 `jena-shacl`。
5. 不做高可用/多实例/多租户；不做前端 UI；不做性能压测优化（N9）。
6. 不在生产窗口内现场修代码：回归失败即回退。
7. 不把审计锚点过程 `sp_audit_anchor` 的 EXECUTE 授予任何应用账号。
8. 不对写状态端点做逐字段差分金标准比对（UUID/TTL 时间戳不可复现）；仅验契约与不变量。
9. 不在 `D:\onto\` 保留第二份变更包；唯一落点为工作区 `onto/docs/migration/`。

## 11. 验收标准（逐条可验证）

| # | 操作 | 预期结果 |
|---|---|---|
| A1 | `mvn -q package` | 构建成功，6 个可执行 jar 产出 |
| A2 | `docker exec pmg-mysql mariadb -N -B -e "SHOW TABLES" onto` | 13 表 + 1 视图；行数与抽样比对一致 |
| A3 | 逐账号 `SHOW GRANTS` 与负向查询 | 无 `ON onto.*`/`ALL`/DDL；`onto_ro` 查治理/审计表返 1142；`onto_audit_app` 直接 INSERT 审计表被拒 |
| A4 | Fuseki 装载本体后查询三元组数 | 与 **1516** 基线一致（S0 实测；方案原载 1557 已因本体收敛作废）或逐条有书面解释；`/health` 200 |
| A5 | Ontop 接 `onto` 跑 def/vkg 查询语料 | 差分 = 0 或差异逐条有处置；`NOT EXISTS`/`SERVICE` 负向行为一致 |
| A6 | 启动 5 服务 + MCP，逐个 `/health` | 全部 200；MCP 6 工具 2 资源可用 |
| A7 | `mvn test`（JUnit 全量） | 172/172，0 失败；报告含真实端点 health 指纹 |
| A8 | 故障注入：停 Fuseki/Ontop/容器、模拟超时、并发双击 | 依次 503 / 503(502) / 503 / 504；并发仅一方成功 |
| A9 | C7/C8 审计链自校验 | 拒改 45000；哈希链自校验通过；历史数据原文一致 |
| A10 | 中文路径冒烟 + 目标机重启 | JDK/Fuseki/Ontop/WinSW/MCP 无乱码无路径失败；常驻服务自恢复 |
| A11 | 切换与回退演练 | 30 分钟内切回旧栈且数据不丢；演练记录归档 |

## 12. 已冻结决策与 P0 前置缺口

**已冻结（本次确认）**：范围=全量重写；历史审计链=延续；§9 其余 7 项采纳方案默认值（Ontop 锁 5.1.0、推理差异优先物化闭包、demo/probe/ETL 不重写、Spring Boot 3.3.x、通用命名、容器 3306 已发布沿用、目标机 4 核 8 GB）。

**6 项 P0 前置缺口（开工前必须补齐，缺一即阻塞）**——对应方案 §10.2，落实为 S0 任务：

| # | 缺口 | 补齐动作 | 归属任务 |
|---|---|---|---|
| P0-1 | 现网基线可复现 | 旧栈重建说明或只读访问；导出 `audit-v1-export.sql`、本体 TTL、仓库配置、172 项请求/期望快照 | M1 |
| P0-2 | 版本停留在区间 | 冻结具体版本 + SHA256（Fuseki 5.6.0 / Ontop 5.1.0 / Spring Boot 3.3.x 末版 / Connector/J 3.x / Temurin 17 / Maven 3.9.x / WinSW / 容器镜像标签）+ 离线仓库/许可清单 | M1 |
| P0-3 | 接口契约未成文 | 抽取 5 个服务端点 + MCP 6 工具 2 资源的请求/响应 JSON Schema、错误信封、`regNo`/`audit_seq`/`elapsedMs` 口径 | M1 / design |
| P0-4 | 172 项用例缺可执行清单 | 整理 ID/服务/请求/期望/前置种子/对应旧测试行号，重点 Action_Control 112 项与 MCP 15 项 | M1 / M7 |
| P0-5 | 审计链跨栈接续与回退口径 | 以旧 `t_audit_head.last_seq/last_hash` 为种子；短停写；回退按 `seq` 升序原文回灌不重算哈希 | M4 / design |
| P0-6 | 口令与密钥管理 | 脚本不写死口令；首次安装生成随机口令写入服务环境变量；root 仅初始化；`vkg.properties` 换 `onto_ro` | M3 / design |

### Phase 2 需求边界定稿（2026-12-19）

| # | 追问点 | 用户决策 | 影响 |
|---|---|---|---|
| Q1 | 变更包落点分裂（工作区 `onto/` vs `D:\onto\`） | **统一到工作区 `onto/`** | S0 记录、35 份金标准、2 脚本、Connector/J 已迁入 `onto/`；原型 Git 同仓可追溯；中文路径风险 R5 移交 design |
| Q2 | 数据库口径（单库 onto vs 三库分置） | **仍按单库 onto** | 推翻 S0 记录 §5 初稿的「三库分置」；恢复原方案三库合并 + onto_* 四账号；新增 DDL 迁移/回灌/C7-C8/授权矩阵增量工作，纳入 M3/A2/A3 |
| Q3 | 写状态端点验收（无法逐字段差分） | **比契约与不变量** | 写端点改验错误码/状态机/字段集/幂等/审计落库；与 M7 响应级差分分离；已写入 §8 异常场景与 §10 第 8 条 |

> 门禁：Phase 2 已定稿，进入 Phase 3 生成 design.md。未确认前不改代码。
