# onto_console 通用本体管理端 技术设计（design）

> 本文件是《操作本体·通用管理端架构设计 v2.3》（同目录 `操作本体·通用管理端架构设计-v2.3.html`）的工程化设计摘编，章节编号与母本一致以便回查；冲突时以母本为准并同步修订本文件。需求编号见 `proposal.md`。

## 1. 技术选型及理由

| 项 | 选型 | 采用理由 | 不采用的方案及理由 |
|---|---|---|---|
| 语言 / JDK | Java 17（父 POM `java.version=17`） | 与 onto/platform 反应堆一致；团队工具链单一 | 不用 Python：用户明确要求，且本工程与既有 Java 基线同仓同构建 |
| 服务框架 | Spring Boot 3.5.16（`spring-boot-starter-web`） | 与 onto_actions / onto_context / onto_connectors / onto_instances 同版本；REST 与静态资源同源托管 | 不用 Node 服务端 / 轻量 HTTP 库：需与既有基线一致 |
| RDF 与查询 | RDF4J 5.1.4（Turtle 解析、内存仓、SPARQL 引擎） | 由 platform 父 POM 的 rdf4j-bom 统一管理；进程内即可完成解析、查询与指纹，无需外部服务 | 不用 Fuseki 端点 / Ontop / 关系库：会引入第二数据源与运维依赖，违反「唯一 TTL 源」 |
| 配置与序列化 | SnakeYAML（Spring Boot 自带）读 Profile；Jackson 出 JSON 信封 | 进程内解析，不调用外部命令；保留注释的文本级改写由自研最小改写完成 | 不用外部 CLI 或脚本转换 YAML |
| 指纹 | JDK `MessageDigest` 对规范化 N-Triples 取 SHA-256 | 零额外依赖；指纹随响应返回、可复核 | 不对原始文件字节取哈希：格式空白变化不应改变语义指纹 |
| 测试 | JUnit 5（父 POM 统一）+ Spring Boot Test | 单测、契约与集成测试均为 Java 用例 | 不引入 Python 测试脚手架 |
| 构建 | Maven 反应堆新增模块 `onto/platform/onto_console`，`spring-boot-maven-plugin` 产出可执行 jar | 与既有 8 个模块同一构建命令 `mvn -pl onto_console -am package` | 不新建独立 Gradle / 脚本工程 |
| 前端 | Vue 3 + TypeScript + Vite，产物复制到 `onto_console/src/main/resources/static/` | 用户定案；构建产物为静态资源，运行期不需要 Node | 不用服务端模板渲染：表 / 图 / 表单全部由 schema 驱动，需要组件化状态 |
| 图可视化 | Cytoscape.js（MIT） | 增量增删节点、点击 / 双击事件满足「主画布实例图 + 右栏下钻」受控子图 | 不用重型图分析库：本视图不做图算法 |
| 表格与表单 | 轻量自研表格与表单（按需引入 UI 库） | 列与字段全部由描述符生成，无需重型数据网格 | 不写针对具体本体的表页面 |
| 运维脚本 | PowerShell（沿用 `onto/scripts/*.ps1`）或 JDK 命令 | 与 onto 基线一致；不新增 Python 脚本 | 不写 `.py` 运维脚本 |

## 2. 总体架构

单进程服务：前端静态资源同源托管；后端由 `ProfileRegistry` 注入声明，分为「查看链（只读）」与「轻量保存链（仅声明的可编辑目标）」。

```
                     Browser (Vue 3 + TS + Vite build in static/)
                               │  JSON /api/v1/*
                 ┌─────────────┴─────────────┐
  查看链（只读）  │  QueryController           │  轻量保存链（仅 edit.targets）
                 │  └ QueryPlanner →          │  EditController → EditService
                 │     TemplateRegistry /     │    ├ SelfCheck（整文件重解析 + 字段级）
                 │     GraphService           │    ├ TtlSectionAdapter → PatchEngine（块级）
                 │        └ TtlStore ─────────┼──→ 工作区 TTL 文件（可选 git commit）
                 │  StatusController /        │    └ 写前指纹比对 → 写盘 → TtlStore.reload
                 │  ReloadController          │
                 │  ProfileController ────────┼──→ profiles/<name>.profile.yaml
                 └────────────────────────────┘
                         ProfileRegistry（唯一配置源）
                   TTL 文件（唯一读取源） · Git 工作区 · 运行端（外部，不由控制台调用）
```

- 查看链只由本地 `TtlStore` 供数：TTL 解析为 RDF4J 内存仓，所有查询在同一内存仓执行同一套 SPARQL 模板或受控构造器。
- 保存链只改工作区 TTL，成功后就地重载内存仓；不编排发布、不对接运行端。
- 控制台不含任何 SPARQL 端点或数据库客户端、配置项与依赖。

## 3. 模块划分与职责

### 3.1 工程落位

- 归口目录 `onto/console/`：`docs/`（设计母本 + SDD 文档 + 布局）、`profiles/`（参考 Profile）、`web/`（Vue 前端工程）。
- 后端模块 `onto/platform/onto_console/`，加入 `onto/platform/pom.xml` 反应堆；对既有业务模块无编译依赖。

### 3.2 后端包与职责

| 包 | 职责 | 关键类型 |
|---|---|---|
| `org.onto.console` | 启动类、配置属性绑定 | `ConsoleApplication`、`ConsoleProperties` |
| `profile` | Profile 加载、默认值合成、字段描述符、与 TTL 对账 | `ProfileRegistry`（唯一配置源）、`ProfileLoader`、`ProfileDefaults`、`ProfileConsistency`、`FieldDescriptor`、`TargetDef`、`ProfileModel` |
| `query` | 唯一内存仓、模板白名单、六能力查询规划、三层图数据通道 | `TtlStore`、`QueryPlanner`、`LayerCatalog`、`GraphService`、`TemplateRegistry` |
| `edit` | 轻量保存：字段校验、源适配器 SPI、块级补丁、写前指纹、可选 Git 提交 | `EditService`、`SourceAdapter`（SPI）、`TtlSectionAdapter`、`PatchEngine`、`SelfCheck`、`GitCommit` |
| `web` | REST 控制器、统一错误信封、写请求意图与同源校验 | `QueryController`、`StatusController`、`ProfileController`、`EditController`、`ApiException`、`GlobalExceptionHandler` |

### 3.3 前端组件

| 组件 | 职责 | 数据来源 |
|---|---|---|
| `SearchPalette` | 顶栏全局检索浮层：按层分组、键盘选择、直达行或图 | `verb=search` |
| `SchemaTable` | 描述符驱动的表：列、排序、筛选、分页、列显隐、密度、行展开 | `verb=list / search` |
| `GraphCanvas` | 图层 1 实例图画布：缩放、平移、设根、展开 / 收起、图例、节点搜索 | `verb=neighbors&plane=1` |
| `CategoryPanel` | 图层 2 类目（条目数）与图层 3 明细列表；点类目下钻 | `plane=2 / plane=3` |
| `DetailDrawer` | 详情：字段、反向引用、校验状态、定义区、「在图查看」 | `verb=get`、`validate` |
| `EditDialog` | 编辑弹层：表单 → 自检 → diff 预览 → 确认写盘 | `POST /api/v1/edit`（先 dryRun） |
| `StatusPill` | 文件状态胶囊：短指纹、状态色、重载入口 | `GET /api/v1/status`、`POST /api/v1/reload` |
| `ConfigPage` | 配置项列表、来源标注、恢复默认、从 TTL 发现、保存 | `GET/PUT /profile/config`、`POST /profile/discover` |

依赖方向：`web → query/profile/edit → profile`；`edit` 仅依赖 `TtlStore` 的重载能力，不依赖 `query` 内部；`profile` 不依赖 `web`。所有领域差异只经 Profile 与字段描述符进入，代码只认层键与 target key。

## 4. 端到端数据流

**只读查询**：请求 → 参数校验（层键 / target / 描述符字段 / IRI 白名单）→ `ProfileRegistry` 取绑定 → `QueryPlanner` 选模板或生成受控查询 → `TtlStore` 内存仓执行 → 结果归一化（按描述符转 JSON 类型、引用批量补标签、多值恒数组、schema 对齐）→ 响应包（含 `meta`：来源、指纹、工作区状态、截断、耗时、生成时间）。

**图视图三层**：图层 1 `neighbors&plane=1&focus=<事实>`（默认 1 跳、可调 2；白名单事实关系 + 已发生行动 `onFact` 边；超预算折叠）；图层 2 `plane=2&inspect=<节点>`（按 `graph.categories` 归类为 ≤ 9 个类目，只给 `count`，`count=0` 不下发；行动节点先经 `ofAction` 跳一次到动作定义）；图层 3 `plane=3&inspect=<节点>&category=<类目>`（条目列表带 `sourceLayer` 与校验状态，参数类目附字段表，超 `itemsPerCategory` 置 `meta.itemsTruncated`）。

**轻量保存**：表单 → `POST /api/v1/edit`（`dryRun=true`）→ `SelfCheck`（整文件重解析 + 必填 / 类型 / 枚举 / 引用 / 唯一性）→ `PatchEngine` 推演 diff 返回（不写盘）→ 用户确认 → 同参数 `dryRun=false` → 写前 `baseFingerprint` 比对 → 块级写盘 → 可选 `git add + commit` → `TtlStore.reload` 取新指纹 → 返回 `{ok, fingerprint, diff, warnings}`。

**配置保存**：`PUT /api/v1/profile/config` → 合并显式项（`null` 恢复默认）→ 配置自检（YAML 结构 + 与当前 TTL 对账）→ 保留注释的最小改写 `profiles/<name>.profile.yaml` → 写盘（受 `edit.commit` 约束）→ 热加载 Profile；失败返回 422 且原文件不变。

## 5. 核心数据结构

**Profile 模型（YAML）**：`profile`、`version`、`namespace{iriBase,prefixes}`、`layers{L1..L6:{key,name,role}}`、`targets[{key,layer,type,labelProperty,fields[],relations[]}]`、`graph{plane1{factRelations[],occurredAction{target,onFact,ofAction}|null},categories[],plane3{itemsPerCategory,paramsExpand},budget{factHops,fanout,nodes}}`、`read{source:"ttl",format:"turtle",strict}`、`queries{templatesDir,standard{...},whitelistOnly}`、`source{adapter,file,sections[]}`、`edit{targets[],commit}`、`view{home{layer,target},pageSize}`。除 `source.file` 外均可省略。出现 `gates` / `publish` / `baseline` 时启动警告并忽略。

**字段描述符**：`key`（camelCase）、`path`（`@id` / RDF 谓词 / `^pred` 反向 / `@type`）、`label`、`datatype`（`iri/string/text/decimal/integer/date/enum/ref`）、`ref`（目标键）、`cardinality`（`one/many`）、`facet`（`id/enum/criterion`）、`filterable`。

**生效配置项**：`{key, value, source: default|derived|explicit, default, editable, hint}`，优先级 `内置默认 < TTL 推导 < Profile 显式`。

**六层**：`L1 meta`（元模型）/ `L2 ontology`（本体）/ `L3 fact`（事实）/ `L4 rule`（事理）/ `L5 action`（行动）/ `L6 governance`（治理）；层序与层键固定。

**查询请求包**：`layer`、`target`、`verb`（`describe|list|get|neighbors|search|validate`）、`id`、`select[]`、`where{text,filter,字段…}`、`orderBy[{field,dir}]`、`page{from,size}`、`include[]`、`plane`、`focus`、`inspect`、`category`。

**响应包不变式**：`schema{layer,target,layerName,fields[]}`、`rows[]`、`total`、`meta{source,fingerprint,worktreeDirty,stale,truncated,itemsTruncated,elapsedMs,profile,generatedAt}`；① rows 键集合等于 schema.fields[].key；② ref 值为 `{id,label}` 或数组；③ 多值字段恒为数组；④ 无结果返回 `[]` 而非 `null`；⑤ 失败走统一错误包。

**行动实例**：`ex:ActionOccurrence`，属性 `ofAction`（→ 动作定义，1）、`onFact`（→ 事实，1）、`occurredAt`、`byActor`、`resultState`；由 `graph.plane1.occurredAction{target,onFact,ofAction}` 绑定，未绑定为 `null`。

**图预算**：`factHops`（默认 1，可调 2）、`fanout` 24、`nodes` 80；图层 2 不计入节点预算；图层 3 每类目默认 20 条；图层 2 / 3 按「节点 IRI + 类目 + 规则集指纹」缓存。

**状态对象**：`status` 返回 `fingerprint / worktreeDirty / loadedAt / stale / parseError{line,column,message} / profile`。

## 6. 关键接口设计

统一前缀 `/api/v1`，JSON UTF-8；写请求须带 `X-Console-Intent: apply` 并做同源校验。本期共 7 个接口。

| # | 方法与路径 | 用途 | 请求要点 | 响应 / 错误 |
|---|---|---|---|---|
| 1 | `POST /api/v1/query` | 统一只读查询（六层 × 六能力，含三层图） | 查询请求包 | `schema/rows/total/meta`；400 / 404 / 504 |
| 2 | `GET /api/v1/status` | 文件状态与加载信息 | — | 状态对象 |
| 3 | `POST /api/v1/reload` | 显式重载内存仓 | 意图头 | `{fingerprint, elapsedMs}`；422 TTL_PARSE_FAILED |
| 4 | `GET /api/v1/profile/config` | 配置项、生效值、来源、默认值 | — | `[{key,value,source,default,editable,hint}]` |
| 5 | `POST /api/v1/profile/discover` | 只读扫描当前 TTL，返回候选目标、字段与主前缀 | — | 候选集合；不写文件 |
| 6 | `PUT /api/v1/profile/config` | 设置配置项（`null` 恢复默认）→ 自检 → 写回 → 热加载 | 配置项集合；意图头 | 422 PROFILE_TTL_MISMATCH（定位配置键） |
| 7 | `POST /api/v1/edit` | 单资源轻量保存，`dryRun` 出 diff 与自检 | `{target,id,op:create|update|delete,fields,dryRun,baseFingerprint}`；意图头 | `{errors[],warnings[],diff,fingerprint}`；403 / 409 / 422 |

**错误码**（附录 B 约定）：400 `BAD_REQUEST` / `PROFILE_INVALID`；403 `EDIT_DISABLED`；404 `RESOURCE_NOT_FOUND` / `TARGET_NOT_FOUND`；409 `STALE_FILE` / `REF_IN_USE` / `ID_CONFLICT` / `BUSY`；422 `EDIT_INVALID`（`errors[{code,field,message}]`）/ `TTL_PARSE_FAILED`（含行列）/ `PROFILE_TTL_MISMATCH`（含配置键）/ `PATCH_ANCHOR_MISSING`；502 `GIT_FAILED`；504 `QUERY_TIMEOUT`。统一错误包：`{error:{code,message,details...}}`（`details` 按需承载 field / key / line / column / refs）。

**接口约定**：路径与字段名固定；实现需调整时先回写本章与母本 §8.4；除上表外不提供任意 SPARQL、批量写或发布接口。

## 7. 状态流转

**文件状态（status 胶囊）**

| 状态 | 判定 | 表现 |
|---|---|---|
| 已加载 | TTL 解析成功并通过规范三元组 SHA-256 得指纹 | 显示短指纹与加载时间；`meta.fingerprint` 返回完整值 |
| 工作区脏 | TTL 文件存在未提交改动 | 黄色胶囊；`meta.worktreeDirty=true`；不影响查看与保存 |
| 已变更未重载 | 磁盘内容哈希 ≠ 内存仓指纹 | 胶囊「TTL 已变更」+ 重载按钮；重载前仍按旧版本响应，`meta.stale=true` |
| 解析失败 | 语法错误或不可读 | 返回 422 并定位行列；`read.strict=true` 时拒绝启动 / 重载，保留旧内存仓与旧指纹 |

**轻量保存**：空闲 →（预览）自检 / 补丁推演 → 成功返回 diff（不写盘）/ 失败 422 定位字段 →（确认）写前指纹比对 → 不一致 409 STALE_FILE / 引用占用 409 / 标识冲突 409 / 互斥 409 BUSY → 块级写盘 → 可选提交（失败 502，文件已写盘）→ 重载取新指纹 → 成功返回并刷新局部视图。

## 8. 错误处理

- **可重试**：查询超时 `QUERY_TIMEOUT`（建议缩小范围，不自动放大重试）；保存互斥 `BUSY`（提示稍后再试）。
- **需用户处理**：`STALE_FILE`（提示重载后重做）、`REF_IN_USE`（列出引用方并可跳转）、`ID_CONFLICT`（建议未占用标识）、`EDIT_INVALID`（字段级定位）、`PROFILE_TTL_MISMATCH`（配置键定位）、`PATCH_ANCHOR_MISSING`（源文件结构不符合适配器约定）。
- **降级**：未绑定层 / 目标返回空集或未启用标记；`occurredAction=null` 时图层 1 只画事实网络、图层 2 行动侧给空态与动作表链接；未绑定 fact 目标时图视图提示「事实层未启用」；超预算折叠并置截断标记；`GIT_FAILED` 时文件已写盘、提示手动提交。
- **凭错误包契约**：所有对外错误必须落附表错误码，禁止裸 500；解析错误带行列，校验错误带字段 / 配置键。

## 9. 权限、安全与隐私

- 默认仅监听 `127.0.0.1`；本期无登录态与权限体系，依赖本机回环边界；跨机访问由部署方另加反向代理鉴权与 TLS（C8）。
- 写请求（reload / edit / profile 配置）须携带 `X-Console-Intent: apply` 并校验同源来源；缺头或跨源拒绝。
- 只读性保障：协议无自由 SPARQL 文本入口；模板启动时做语法树校验，仅允许 SELECT / DESCRIBE / CONSTRUCT；构造器只生成查询片段；根标识与引用过滤值必须落在 Profile 声明的命名空间内并做完整 IRI 转义。
- 不存储、不传输凭据；控制台不持有也不接受任何端点或数据库连接配置。
- 编辑范围由 `edit.targets` 白名单决定，拒绝 `@id`、反向路径字段与 L1 元模型目标；删除被引用资源需先解引用；写前指纹防止覆盖外部改动。

## 10. 性能考虑与降级方案

- **预算**：查询超时默认 10 s（`CONSOLE_TIMEOUT_MS`）、单次返回行数上限、图扇出 24 / 总节点 80（`graph.budget.nodes` 可覆盖 `CONSOLE_GRAPH_LIMIT`）、每类目条目 20；信号量默认 4；超限以 `meta.truncated` / `meta.itemsTruncated` 与折叠节点明示。
- **指纹缓存**：内存仓按内容指纹缓存，未变更不重解析；图层 2 / 3 结果按「节点 IRI + 类目 + 规则集指纹」缓存；引用标签批量补全，避免 N+1。
- **前端**：分页由后端执行不整表下发；搜索输入 250 ms 防抖；切换层 / 目标 ≤ 300 ms，操作首帧反馈 ≤ 100 ms（骨架 / 局部加载）。
- **降级**：TTL 规模过大时按层分文件并仅解析声明的文件（C3 预留）；启动预检文件大小与三元组数阈值并告警（R6）；超预算折叠而非截断报错；解析失败保留旧内存仓。
- **基线**：首屏可交互 ≤ 2 s；单层 list（50 行）P95 ≤ 500 ms；neighbors plane=1 P95 ≤ 500 ms；get ≤ 150 ms。

## 11. 目录结构

```
onto/console/
├─ README.md
├─ docs/
│  ├─ 操作本体·通用管理端架构设计-v2.3.html   # 设计母本（唯一架构口径）
│  ├─ proposal.md / design.md / tasks.md / project_rules.md
│  └─ layouts/                                # 页面布局示意
├─ profiles/reference.profile.yaml
└─ web/                                       # Vue 3 + TS + Vite（T7 起创建）
   ├─ src/{components,views,api,router,stores}/
   ├─ index.html / vite.config.ts / package.json
onto/platform/onto_console/
├─ pom.xml
├─ src/main/java/org/onto/console/
│  ├─ ConsoleApplication.java · ConsoleProperties.java
│  ├─ profile/ · query/ · edit/ · web/
├─ src/main/resources/
│  ├─ application.yml
│  └─ static/                                 # 前端构建产物复制到此
└─ src/test/java/org/onto/console/...
```

## 12. 需求-方案对应关系

| 需求 | 设计章节 | 主要落点（任务） |
|---|---|---|
| R1 六层导航与层目录 | §2、§3.2、§4 | T1、T5（describe）、T7、T8 |
| R2 表视图 | §3.3、§4、§5 | T5、T8 |
| R3 图视图三层 | §4、§5、§6 | T10、T11 |
| R4 检索、详情与联动 | §3.3、§4、§6 | T6、T8、T9 |
| R5 统一查询协议 | §4、§5、§6、§9 | T2、T4、T5、T6、T10 |
| R6 Profile 配置与配置页 | §3、§5、§6、§8 | T3、T13 |
| R7 轻量编辑 | §3.2、§4、§6、§7、§9 | T12、T13 |
| R8 文件状态与重载 | §5、§6、§7 | T2、T7 |
| R9 通用性与零领域绑定 | §3.2、§9、§11 | T3、T5、T14 |
| R10 技术栈与工具链约束 | §1、§3、§11 | T1、T7、T14 |
| R11 体验与性能基线 | §4、§10 | T8、T9、T11、T14 |
| R12 交付与开箱即用 | §10、§11 | T14 |
| 验收 A1–A15 | — | T14 统一验收（各任务完成标准覆盖对应条目） |
