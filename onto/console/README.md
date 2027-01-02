# onto_console · 通用本体管理端

面向任意 RDF 本体的**查看优先**管理端。以 **Profile 驱动**接入六层语义模型，以**标准化查询协议**支撑「表化明细查看 + 图化关联查看」；编辑收缩为**轻量就地保存**（自检 + diff + 写回 TTL，可选 Git 提交）。控制台代码不绑定任何具体领域的命名空间、资源编号或计数基线。

**唯一数据来源是 TTL 文件**：查看、自检、补丁与 diff 全部基于同一份 TTL 解析结果（RDF4J 内存仓）；控制台不连接任何 SPARQL 端点或数据库。**Profile 只保留 TTL 无法表达的接入配置**：每项有内置默认值或从 TTL 推导的默认值，常规维护通过管理端配置页完成，显式声明与 TTL 自检对账。

本目录是管理端的归口工程目录，当前阶段为**设计定稿（本期设计 v2.3）+ SDD 工程化实施中**（T1 脚手架、T2 TTL 内存仓与状态/重载、T3 Profile 默认值合成与配置接口、T4 字段描述符与只读模板注册表、T5 统一查询协议 describe/list/get、T6 search/validate 与跨层检索、T7 前端工程脚手架与主框架已完成）。

**文档入口（已发布，唯一交付文档）**：[在线查看 / 转发](https://workbuddy.link/p/WVobJYus1HX5BdixPh19QW) · [资料库编辑态](https://www.workbuddy.cn/space/d/WVobJYus1HX5BdixPh19QW) · 源文件 `docs/操作本体·通用管理端架构设计-v2.3.html`

## 目录约定

```
onto/console/
├─ README.md                              # 本文件
├─ docs/
│  ├─ 操作本体·通用管理端架构设计-v2.3.html   # 设计母本（唯一架构口径）
│  ├─ proposal.md                          # SDD 需求说明（做什么）
│  ├─ design.md                            # SDD 技术设计（怎么做，母本摘编）
│  ├─ layouts/                             # SDD 页面布局示意（6 页）
│  ├─ tasks.md                             # SDD 任务清单 T1–T14
│  └─ project_rules.md                     # SDD 执行规则
├─ profiles/
│  └─ reference.profile.yaml              # 通用参考 Profile（占位命名空间 ex:）
└─ web/                                   # 前端工程（Vue 3 + TS + Vite）
```

后端模块落地在 `onto/platform/onto_console`（`src/main/java`），纳入 `platform/pom.xml` 反应堆，共享 Java 17、Spring Boot 3.5.16 与 RDF4J BOM 5.1.4；前端工程在 `onto/console/web`，`npm run build` 产物复制到 `onto_console` 的 `src/main/resources/static` 随 jar 同源托管。不在此目录重复维护。

前端本地开发：`cd onto/console/web && npm install && npm run dev`（`/api` 代理到 `127.0.0.1:7320`）；`npm run build` 会先做类型检查与构建，再把 `dist` 同步到后端 `static/`，随后 `mvn -pl onto_console -am package` 即可由 jar 同源访问。

## 本期决策速览（详见设计文档）

| 主题 | 结论 |
|---|---|
| 本期重心 | **查看优先**：表 / 图 / 检索 / 联动 / 体验做深；编辑仅保留轻量就地保存，默认只读 |
| 六层语义 | L1 元模型 / L2 本体 / L3 事实 / L4 事理 / L5 行动 / L6 治理；层序固定，层内绑定由 Profile 声明 |
| 读取源 | **唯一基于 TTL**：解析 Profile 声明的 TTL 文件进 RDF4J 内存仓，执行同一套 SPARQL 模板；不设 `endpoint` / `hybrid` 模式，不连接任何 SPARQL 端点或数据库 |
| 接入配置 | Profile 只含 TTL 无法表达的声明（目标绑定、字段描述符、图视图绑定、可编辑目标、查看默认项）；生效值按 `内置默认 < TTL 推导 < Profile 显式` 合成；配置页提供来源标注、恢复默认、从 TTL 发现；保存走同一条轻量保存链路 |
| 技术栈 | **后端与 onto 基线一致，全 Java 工具链**：Java 17、Spring Boot 3.5.16、RDF4J 5.1.4、Jackson、JUnit 5、Maven（`onto/platform` 反应堆）；运维脚本用 PowerShell；**不用 Python**（无 Python 运行时、pip 依赖或 `.py` 脚本）。前端 Vue 3 + TypeScript + Vite（`onto/console/web`），仅构建期需 Node |
| 运行形态 | 单进程 Java 17 / Spring Boot 3.5.16，`127.0.0.1:7320`；前端为 Vue 3 + Vite 工程，构建产物随 jar 的 `static/` 同源托管，运行期不需要 Node |
| 标准化查询 | `POST /api/v1/query`：`layer + target + verb`，六能力 `describe / list / get / neighbors / search / validate` 对六层统一开放；响应自带 `schema` 与 `meta`（含 `fingerprint`、`worktreeDirty`） |
| 字段描述符 | Profile 中声明一次（key/path/label/datatype/ref/cardinality/facet/filterable），表列、明细、图标签、表单、查询 schema 五处共用 |
| 查看体验 | 三区一栏（层导航 / 主区 / 详情抽屉 + 顶栏）；三步可达（搜索→详情 2 步，层→表 1 步，事实→依据 3 步）；表视图有排序、按类型生成的筛选、后端分页（默认 50）、列显隐、密度、行展开；全局检索 `Ctrl+K`；状态全入 URL；图视图三层（实例图 / 归类层 / 明细层）；体验基线见设计 §5.6 |
| 图视图 | 图层 1 主画布只放实例（L3 事实—事实关系 + L5 已发生行动）；图层 2 归类层按固定类目（内置 8 类 + 兜底「其他」）归档，只给条目数、空类目不显示、不做状态汇总；图层 3 明细层列出具体条目，带来源层与校验状态；L1 不进图；图 ↔ 表共享选中态与 URL |
| 已发生行动 | 独立 L5 行动实例（占位类 `ex:ActionOccurrence`，属性 `ofAction / onFact / occurredAt / byActor / resultState`）；Profile 声明 `occurredAction{target, onFact, ofAction}`，行动侧四类目经 `ofAction` 一跳参照；未接入时图层 1 只画事实网络，图层 2 行动侧给空态提示（见设计 §5.3 / 附录 D） |
| 轻量编辑 | 默认只读（`edit.targets: []`）；开启后仅单资源 `create / update / delete`：表单 → 保存自检（整文件重解析 + 必填/类型/枚举/引用；错误阻断、警告放行）→ 块级补丁 + diff 预览 → 写盘（写前指纹比对，可选 `git commit`）→ 重载；`POST /api/v1/edit`，先 `dryRun` 再确认 |
| 本期不做 | 变更集与状态机、校验闸门流程、PR 自动化、发布/回滚编排、审计目录、批量编辑、多格式适配（后续 V2 按需） |
| 文件状态 | 状态胶囊读 `GET /api/v1/status`：TTL 内容指纹（SHA-256）/ 工作区脏 / 已变更未重载 / 解析失败；不比较任何外部端点 |

## 唯一基于 TTL 的边界

| 方面 | 约定 |
|---|---|
| 读取 | 仅解析 TTL 文件（`read.source: ttl`，固定值）；解析入 RDF4J 内存仓后执行同一套 SPARQL 模板 |
| 写入 | 仅改工作区中的 TTL 文本（块级补丁 + 等价兜底）；默认只写工作区，`edit.commit=true` 时多一次 `git add + commit`，不 push、不开 PR |
| 运行端 | Fuseki 等三元组存储只是 TTL 的下游消费方：由既有部署流程加载；控制台不含任何端点/数据库客户端与配置项，也不编排发布 |
| 规模 | TTL 很大时按层分文件并仅解析 Profile 声明的文件；内存仓按内容指纹缓存；L3 事实以 TTL 快照/归档提供，不退回端点读取 |
| 通用性 | 任意 TTL 文件 + 一份 Profile 即可接入，无需预建数据集或配置端点 |

## 下一步实施（从 M0 开始）

1. 建后端模块：`onto/platform/onto_console` 加入 `platform/pom.xml`，继承父 POM 的 Java 17 / Spring Boot 3.5.16 / RDF4J BOM 5.1.4，引入 `spring-boot-starter-web` 与 RDF4J 解析/内存仓/SPARQL 依赖（见设计 §8.1 技术栈基线、§8.2 工程结构）。
2. 建前端工程：`onto/console/web`（Vue 3 + TypeScript + Vite），开发期将 `/api` 代理到 `127.0.0.1:7320`；`npm run build` 产物复制到 `onto_console` 的 `src/main/resources/static`（见设计 §8.1、§8.2）。
3. M0 骨架：`TtlStore`（TTL → 内存仓 + SHA-256 指纹）→ `ProfileRegistry` / `ProfileDefaults`（默认值合成）→ `TemplateRegistry` → `POST /api/v1/query` 的 `describe / list / get`（先以参考 Profile 打通，验收见 §9.2「默认值可启动」）。
4. 里程碑与完成判据按设计 §9.1 执行：M0 骨架与查询协议 → M1 表视图与查看体验 → M2 图视图 → M3 轻量编辑与配置页 → M4 打磨与交付包（演示 TTL + 启动脚本）。
5. 接入真实本体前先落实两条前置约定：L3 事实以 TTL 快照/归档提供（C5）；如需行动节点，按附录 D 补 L5 行动实例（C6）。

## 相关既有文档

- `onto/docs/操作本体·总体方案-v2.html`
- `onto/docs/操作本体·详细设计-v2.html`

## 状态

- [x] 设计定稿：本期设计 v2.3（`docs/操作本体·通用管理端架构设计-v2.3.html`）
- [x] SDD 规范文档集（`docs/proposal.md` / `design.md` / `layouts/` / `tasks.md` / `project_rules.md`）
- [x] 参考 Profile（`profiles/reference.profile.yaml`）
- [x] T1 后端模块脚手架与运行基线（`onto/platform/onto_console`，`mvn -pl onto_console -am test` 通过）
- [x] T2 TtlStore 与文件状态 / 重载（规范化 N-Triples SHA-256 指纹、四态判定、意图头同源校验、422 行列定位；20 项单测通过）
- [x] T3 Profile 加载、默认值合成与配置接口（仅 `source.file` 可启动、内置 < 推导 < 显式、对账 422 定位配置键、最小改写保留注释、discover 只读；29 项单测通过）
- [x] T4 字段描述符与只读模板注册表（描述符缺省值与推断/校验、`std/<verb>-<target>.rq` 加载与缓存、仅 SELECT/DESCRIBE/CONSTRUCT 语法树校验、目录缺失降级；39 项单测通过）
- [x] T5 统一查询协议 describe / list / get（请求校验、模板优先与参数化构造、批量取值与引用标签、五条响应不变式、meta、排序三态与分页、504 超时；50 项单测通过）
- [x] T6 search / validate 与跨层检索（检索范围限定标识/标签/描述/判据文本并支持结构化过滤、省略 layer 跨层并行分组、六层校验状态「成立 / 不成立 / 不可判定 / —」、36 组契约测试；57 项测试通过）
- [x] T7 前端工程脚手架与主框架（`onto/console/web` Vue 3 + TS + Vite、`/api` 代理、构建产物同步到后端 `static/`、顶栏 / 层导航 L1–L6 灰显与计数 / 目标标签页 / 表图视图切换 / 详情抽屉容器 / 状态胶囊与重载、四元组与下钻分页入 URL；`npm run build` 通过，浏览器 19 项交互检查通过）
- [ ] T8 表视图与详情抽屉（查看体验）
- [ ] T9 全局检索浮层与联动
- [ ] T10 三层图数据通道（neighbors plane=1/2/3）
- [ ] T11 图视图前端（GraphCanvas + CategoryPanel + 联动）
- [ ] T12 轻量编辑后端（自检 / 补丁 / 写盘 / 可选 commit）
- [ ] T13 编辑弹层与配置页
- [ ] T14 演示 TTL、交付包与验收记录
