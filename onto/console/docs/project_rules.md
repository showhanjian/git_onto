# AI 开发规则（project_rules）

> 本文件约束后续 AI 在本工程中执行任务时的行为，不包含具体实现细节；与 `design.md` 冲突时以 `design.md` 为准。

## 1. 任务范围控制

- 一次只执行 `tasks.md` 中编号明确的单个任务；开工前先声明任务编号。
- 不做任务范围外的「顺手优化」；发现的问题记录到 `tasks.md` 的后续任务或备注，不直接改代码。
- 所有功能以 `proposal.md` 与设计母本 v2.3 为准，不擅自扩展；不添加用户未提出的需求。
- 禁止引入本期明确不做的能力（变更集 / 审批 / 闸门 / PR 自动化 / 发布编排 / 审计目录 / 任意 SPARQL 执行器 / 端点或数据库直连 / 登录与多租户 / Python 运行时）。

## 2. 单一任务原则与完成标准验收

- 每个任务完成后，对照该任务「完成标准」与「验证方式」逐项自检。
- 汇报四项：修改了哪些文件 / 如何验证 / 验证结果 / 剩余风险或后续建议；汇报后停止，等待确认。
- 未通过验收不得进入下一任务；不得跳过、不得合并提交多个任务。
- 每个任务收尾时运行受影响的测试；涉及前端的任务需实际构建并检查页面。

## 3. 异常与依赖处理

- 文档缺失、依赖冲突、需求不清晰时立即停止并提问，不猜测。
- 不引入未经确认的依赖；新增依赖必须先说明必要性并获确认。
- 构建或测试失败时先定位根因，不通过删除测试或跳过校验的方式绕过。

## 4. 语言、框架与包管理

- 后端：Java 17、Spring Boot 3.5.16、RDF4J 5.1.4、SnakeYAML、Jackson、JUnit 5、Maven（并入 `onto/platform` 反应堆），版本由父 POM 统一管理，不任意升降版本。
- 前端：Vue 3 + TypeScript + Vite，位于 `onto/console/web/`；包管理使用 npm；新增前端依赖须说明必要性。
- 运维脚本：PowerShell 或 JDK 命令；**不使用 Python**（不引入运行时、pip 依赖或 `.py` 脚本）。
- 不引入任何 SPARQL 端点客户端或数据库驱动依赖。

## 5. 目录结构与模块隔离

- 遵守 `design.md` §11 目录结构：设计 / 过程文档与 Profile 在 `onto/console/`；后端在 `onto/platform/onto_console/`；前端在 `onto/console/web/`。
- 包依赖方向：`web → query / profile / edit → profile`；`profile` 不依赖 `web`；`edit` 不依赖 `query` 内部实现；后端模块不依赖其他业务模块。
- 前端构建产物（`dist`）复制到 `onto_console/src/main/resources/static/`，不手改生成物。
- 不向 `onto/console/` 放置后端源码，不在 `onto_console/` 重复维护前端源码。

## 6. 命名与代码风格

- Java 包根 `org.onto.console`，按 `profile / query / edit / web` 分包；类名与 `design.md` §3.2 保持术语一致（层键 `L1–L6`、target key、描述符字段名）。
- 前端组件与 `design.md` §3.3 组件表一致（`SearchPalette`、`SchemaTable`、`GraphCanvas`、`CategoryPanel`、`DetailDrawer`、`EditDialog`、`StatusPill`、`ConfigPage`）。
- 代码只引用层键与 target key，不得出现任何具体领域命名空间、资源编号或业务计数；示例数据统一使用占位命名空间 `ex:`。
- 文本编码 UTF-8；JSON 字段使用 camelCase（与设计接口字段一致）；错误码使用设计附录 B 的大写下划线常量。
- 格式化：保持同一模块内现有风格；提交前保证可编译、测试通过。

## 7. 安全与隐私红线

- 默认仅监听回环地址 `127.0.0.1`，不得默认放开外网绑定。
- 只读协议不得暴露任意 SPARQL 文本入口；模板只允许 SELECT / DESCRIBE / CONSTRUCT；资源标识必须经命名空间白名单校验与转义。
- 写请求必须校验 `X-Console-Intent: apply` 与同源来源；不得绕过。
- 不记录、不写入、不输出任何凭据或密钥；不引入任何外部端点或数据库连接配置。
- 编辑不得触碰目标块之外的字节；写盘前必须做指纹比对与等价兜底。

## 8. 文档同步

- 实现与文档不一致时，先更新文档并说明，再继续实现；接口路径或字段调整须同步回写 `design.md` §6 与设计母本 v2.3 §8.4。
- 新增任务、调整顺序或范围时同步更新 `tasks.md`；验收结论记录在 `docs/acceptance.md`。
- 设计母本 v2.3 是唯一架构口径；不改其结论，只做一致性引用。

## 9. Git 提交规则

- 每个任务验收通过后单独提交，只暂存本任务相关文件（`git add <files>`，避免把无关改动或临时产物带入）。
- 提交信息格式：`feat: complete T<编号> <任务名>`（例如 `feat: complete T1 后端模块脚手架与运行基线`）。
- 不 `push --force`、不改写已有历史、不跳过钩子；需要推送时按当前分支正常推送。
- 临时文件、构建产物、本地口令不提交（遵循 `.gitignore`）。
