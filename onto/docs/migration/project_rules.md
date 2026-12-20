# AI 开发规则（project_rules）

> 本文件约束后续 AI 执行迁移任务时的行为，不包含具体实现细节；技术选型与实现口径以 `design.md` 为准，需求范围以 `proposal.md` 为准，任务顺序以 `tasks.md` 为准。
> 适用范围：`onto/` 变更包下的迁移实施（S0–S5）。原型 `docs/` 与 `graphdb/` 运行代码只读参考，不改写。

## 1. 任务范围控制

- 一次只执行 `tasks.md` 中编号明确的单个任务；开始前声明任务编号（如「执行 T1-2」）。
- 不做任务范围外的「顺手优化」；发现新问题写入 `tasks.md` 的遗留项或新增任务，不直接修改代码。
- 不擅自扩展 `proposal.md` 未列出的功能；重点红线：不重写 demo_all.py / agent_t1_probe.py / ETL，不改本体词表 `pmg:` 与业务动作/规则/状态机，不启用 jena-shacl，不做高可用/多租户/前端 UI/性能压测。
- 已标注【已完成】的任务（T0-1 金标准部分）不重复执行；【部分完成】任务只补齐未完成部分。

## 2. 完成标准与验收

- 每个任务完成后，对照该任务「完成标准」逐项自检，并实际执行「验证方式」中的命令/操作。
- 汇报四项：修改了哪些文件 / 如何验证 / 验证结果 / 剩余风险或后续建议。
- 验证不通过不得报完成；汇报后停止，等待用户确认再进入下一任务。
- 差分类任务必须输出「0 未解释差异」或逐条书面解释；禁止跳过差异。

## 3. 异常与依赖处理

- 文档缺失、依赖未就绪、需求不清晰时立即停止并提问，不猜测、不引入未确认依赖。
- 前置依赖未完成的任务不得启动；发现设计与实现不一致时先更新 `design.md` 并说明，再继续实现。
- 上游端点不可达/超时/不支持构造、1062 并发、45000 审计拒改等，一律按 `design.md` §8 错误分类处置，禁止裸 500。
- 差分出现字段级不一致：定位到具体改造点修复或书面解释，不得跳过；写状态端点（UUID/TTL 时间戳）按 Phase 2 决策 3 验契约与不变量，不做逐字段差分。

## 4. 语言、框架与包管理

- 语言/框架：Java 17（本机 Oracle JDK 17.0.12）、Spring Boot BOM 3.3.13（仅依赖版本管理，运行容器为 JDK `HttpServer`）、JUnit 5、Maven 3.9.x；图栈 Fuseki 5.6.0 + Ontop 5.1.0；数据库为阿里云 MySQL 5.7.44（`47.92.224.221:33067`，生产库 `onto` + 测试库 `onto_test`，N2 起本地 `pmg-mysql` 容器已停用）；JDBC 用 MariaDB Connector/J 3.5.11（Ontop 侧兜底 9.1.0）。
- 包管理：Maven 多模块（父 POM `onto-platform`）；新增依赖须先说明必要性并经确认；版本冻结见 `版本与命名清单.md`，不引入区间版本。
- 版本锁定：Ontop 锁 5.1.0、Jena 6.x 不评估、Java 21 不评估（除非走 SDD 变更流程）。

## 5. 目录结构与模块隔离

- 唯一根目录 `D:\My_play\业务本体mcp研究\onto\`（含中文）；9 个一级目录见 `design.md` §11；全部迁移相关文件分类归入此根，不在 `D:\onto\` 保留第二份变更包。
- 遵守模块职责边界：`common` 先行；业务服务只依赖 `common` 与对外端点，不互相直接调用 Java 对象；MCP 经 HTTP 调业务服务，保持与现网一致的进程边界。
- 运行期只访问 `runtime/app/conf/data/db/scripts`，不访问 `platform/`；依赖包（jar/tar.gz/zip）不入库（`.gitignore`）。

## 6. 命名与代码风格

- 命名约定：jar 小写连字符且统一 `onto-` 前缀（`onto-context`/`onto-instances`/`onto-actions`/`onto-connectors`/`onto-mcp`/`onto-admin`），WinSW 服务名大驼峰（`OntoContext` 等，另 `Fuseki`/`Ontop`）；数据集 `onto-def`；库 `onto` / `onto_test`；账号 `onto_app/onto_ro/onto_gov_app/onto_audit_app`；配置键按 `design.md` §5.3 映射（`CD_`/`IQ_`/`AC_`/`T1_BASE`/`T2_BASE`/`T3_BASE`）。
- 编码统一：JVM `-Dfile.encoding=UTF-8 -Duser.timezone=Asia/Shanghai`；MCP stdio 显式 UTF-8 字节流、日志走 stderr；PowerShell 脚本 UTF-8 with BOM、路径参数一律双引号。
- 代码风格：Java 标准惯例；错误码/JSON 信封字段与现网一致（不新增字段）；接口路径、JSON 字段、错误码语义、本体词表与文件名保持不变。

## 7. 安全与隐私红线

- 服务只绑 `127.0.0.1`；MCP stdio 不经网络。
- 禁止库级授权 `ON onto.*` 与 `ALL`/DDL 授予应用账号；`sp_audit_anchor` EXECUTE 不授任何应用账号。
- 口令不写死：首次安装生成随机口令写入服务环境变量/凭据管理，root 仅用于初始化；`vkg.properties` 用 `onto_ro`。
- 敏感数据：`t_user_token.token_jti` 仅治理账号可见；`slots_json`/`scope_json` 按 LONGTEXT 原文迁移，不重算哈希。
- 不上传用户数据到外部服务；金标准与回归报告只含脱敏/合成数据。

## 8. 文档同步

- 实现与 `design.md`/`proposal.md` 不一致时，先更新文档并说明，再继续实现；不静默偏离。
- 每任务完成后回写状态：在 `tasks.md` 任务标题标注【已完成】并附提交号；更新 `S0-基线记录.md`/差分报告/演练记录等对应交付物。
- 结论性口径变更（范围、数据库形态、验收方式、落点）须经用户确认，并在 `proposal.md` 的冻结决策区记录；原型 `docs/` 不改写。

## 9. Git 提交规则

- 每个任务验收通过后单独提交，只提交本任务相关文件；提交信息格式 `feat: complete T<编号> <任务名>`（任务编号保留方案的字母后缀，如 `T3-4a`）。
- 日志类变更单独提交 `chore(log): ...`；不合并多任务提交，不跳过验收。
- 依赖包（jar/tar.gz/zip）、`docs.zip` 备份快照不入库；提交前核对 `git status` 无意外文件。
- 工作区位于含中文路径的仓库，提交前确认无编码损坏；每阶段出口判据通过后，确认工作区干净再进入下一阶段。

> 门禁：本规则与 `design.md` 不冲突、不含绑定实现细节；五文档一致性检查通过后方可进入 Phase 8 逐任务实施。
