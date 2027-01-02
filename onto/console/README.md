# onto_console · 通用本体管理端

面向任意 RDF 本体的**查看与受控维护**管理端。以 **Profile 驱动**接入六层语义模型，以**标准化查询协议**支撑「图化关联查看 + 表化明细查看」，以变更集与块级补丁支撑维护。控制台代码不绑定任何具体领域的命名空间、资源编号或计数基线。

**唯一数据来源是 TTL 文件**：查看、校验、补丁与 diff 全部基于同一份 TTL 解析结果（RDF4J 内存仓）；控制台不连接任何 SPARQL 端点或数据库。**Profile 只保留 TTL 无法表达的接入配置**：每项有内置默认值或从 TTL 推导的默认值，常规维护通过管理端配置页完成（首次接入走向导），显式声明与 TTL 对账。

本目录是管理端的归口工程目录，当前阶段含设计文档与参考 Profile，尚未实现。

## 为什么需要它

本体与知识工程落地后，定义通常以 RDF 文件维护、再载入三元组存储作为运行副本。共性缺口与领域无关：

- **查看**：按三元组阅读噪音大且语义不分层。需要固定的**六层语义模型**（L1 元模型 / L2 本体 / L3 事实 / L4 事理 / L5 行动 / L6 治理）与**双视图**（图化关联 + 表化明细）。
- **维护**：通用 OWL/SHACL 编辑器保存即整文件重序列化，会丢失源文件的注释分区，也不经过任何校验与回归链路。需要**变更集 → 块级补丁 → 四道校验 → Git 评审 → 发布**的受控写通道，事实源始终在 Git 的 TTL 文件中。

## 目录约定

```
onto/console/
├─ README.md                              # 本文件
├─ docs/
│  └─ 操作本体·通用管理端架构设计-v1.7.html   # 架构设计（唯一入口文档）
├─ profiles/
│  └─ reference.profile.yaml              # 通用参考 Profile（草案，占位命名空间 ex:）
├─ web/                                   # 前端工程（Vue 3 + Vite + TS），落地时创建
└─ .audit/                                # 变更集与发布审计（本地，不入库）
```

后端模块落地在 `onto/platform/onto_console`（纳入 `platform/pom.xml` 反应堆，共享 Spring Boot 3.5.16 与 RDF4J BOM 5.1.4），不在此目录重复维护。

## 设计要点（详见设计文档）

| 主题 | 结论 |
|---|---|
| 六层语义 | L1 元模型 / L2 本体 / L3 事实 / L4 事理 / L5 行动 / L6 治理；层序固定，层内绑定由 Profile 声明 |
| 读取源 | **唯一基于 TTL**：解析 Profile 声明的 TTL 文件进 RDF4J 内存仓，执行同一套 SPARQL 模板；不设 `endpoint` / `hybrid` 模式，不连接任何 SPARQL 端点或数据库 |
| 接入配置 | Profile 只含 TTL 无法表达的声明（目标绑定、字段描述符、编辑范围、闸门、发布命令）；生效值按 `内置默认 < TTL 推导 < Profile 显式` 合成；配置页提供来源标注、恢复默认、从 TTL 发现；保存生成 `kind=config` 变更集并经 G2 与 TTL 对账 |
| 运行形态 | 单进程 Spring Boot，`127.0.0.1:7320`；前端静态资源同源托管，运行期不需要 Node |
| 标准化查询 | `POST /api/v1/query`：`layer + target + verb`，六能力 `describe / list / get / neighbors / search / validate` 对六层统一开放；响应自带 `schema` 与 `meta`（含 `fingerprint`、`worktreeDirty`） |
| 字段描述符 | Profile 中声明一次（key/path/label/datatype/ref/cardinality/facet），表列、明细、图标签、表单、查询 schema 五处共用 |
| 查看 | 表视图按描述符生成列；图视图**分三层**：图层 1 主画布只放实例（L3 事实—事实关系 + L5 已发生行动，后者以 TTL 中的 L5 行动实例为前提，接入见设计 §5.3 / 附录 A.4）；图层 2 归类层按固定类目（内置 8 类 + 兜底「其他」）归档，只给条目数、空类目不显示、不做状态汇总；图层 3 明细层按类目列出具体条目（判据原文 / 约束条件 / 参数逐项 / 前置状态），带来源层与校验状态；L1 不进图；图 ↔ 表共享选中态与 URL |
| 维护 | 不直写文件、不连端点；表单 → 变更集 → G1–G3 静态闸门 → 块级补丁 → Git 分支/PR → G4（Profile 声明命令）+ 发布 |
| 事实源 | Git 中的 TTL 文件是唯一定义与事实来源；控制台只读 TTL；发布命令负责把合并后的 TTL 加载到运行端（如 Fuseki），控制台自身不访问运行端 |
| 文件状态 | 状态条读 `GET /api/v1/status`：TTL 内容指纹（SHA-256）/ 工作区脏 / 已变更未重载 / 解析失败；不比较任何外部端点 |

## 唯一基于 TTL 的边界

| 方面 | 约定 |
|---|---|
| 读取 | 仅解析 TTL 文件（`read.source: ttl`，固定值）；解析入 RDF4J 内存仓后执行同一套 SPARQL 模板 |
| 写入 | 仅改 Git 工作区中的 TTL 文本（块级补丁 + 等价兜底）；Git 提交与发布命令是仅有的两个出口 |
| 运行端 | Fuseki 等三元组存储只是 TTL 的下游消费方：由 `publish.commands`（部署方声明）加载 TTL；控制台不含任何端点/数据库客户端与配置项 |
| 规模 | TTL 很大时按层分文件并仅解析 Profile 声明的文件；内存仓按内容指纹缓存；L3 事实以 TTL 快照/归档提供，不退回端点读取 |
| 通用性 | 任意 TTL 文件 + 一份 Profile 即可接入，无需预建数据集或配置端点 |

## 相关既有文档

- `onto/docs/操作本体·总体方案-v2.html`
- `onto/docs/操作本体·详细设计-v2.html`

## 状态

- [x] 通用架构设计 v1.7（2027-01-02 修订）：六层语义、标准化查询协议、Profile 轻量收敛（默认值 + 配置页）、读取唯一基于 TTL、图视图三层（实例图 + 归类层 + 明细层）、L5 行动实例接入路径 1（ofAction / onFact，未接入给空态）
- [x] 参考 Profile 草案（`profiles/reference.profile.yaml`）
- [ ] M0 协议与骨架（ProfileLoader / Registry、ProfileDefaults 与 G2 对账、`describe/list/get`、TemplateRegistry、TtlStore）
- [ ] M1 表视图与层导航
- [ ] M2 图视图（图层 1 实例图 + 图层 2 类目面板 + 图层 3 条目明细 + Cytoscape）
- [ ] M3 补丁引擎与 G1–G3 校验（只读 diff）
- [ ] M4 变更集、描述符驱动表单与配置页（来源标注 / 恢复默认 / 从 TTL 发现 / 保存走 `kind=config` 变更集）
- [ ] M5 提交、发布与回滚

## 待确认 / 待决

1. **六层划分口径**：本稿默认 L1 元模型 / L2 本体 / L3 事实 / L4 事理 / L5 行动 / L6 治理；如既有口径不同，层名可改 Profile，分层逻辑不同则需调整设计 §3.1
2. **L3 事实的 TTL 来源**：唯一基于 TTL 意味着控制台查看的 L3 事实必须是 TTL（快照或归档）；若事实仅存在于关系库，需要部署侧导出 TTL 再纳入事实源，控制台不直连数据库
3. PR 默认走 GitHub 还是本地分支（`CONSOLE_PR_MODE=github|local`）
4. 是否首版即支持多文件事实源合并（建议后置）
5. 是否封装为常驻系统服务（建议首版手工启动）
6. **已定（路径 1）「已发生行动」的 TTL 表示**：独立的 L5 行动实例资源（占位类 `ex:ActionOccurrence`，属性 `ofAction / onFact / occurredAt / byActor / resultState`），Profile 声明 `occurredAction{target, onFact, ofAction}`，行动侧类目经 `ofAction` 一跳参照；参考 Profile 暂取 `null`，接入三步见设计 §5.3 与附录 A.4
