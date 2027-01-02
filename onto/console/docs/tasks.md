# onto_console 任务清单（tasks）

> 排序原则：基础设施 → 查询内核 → 前端查看 → 图视图 → 轻量编辑 → 交付验收。
> 每个任务的「完成标准」均须通过命令、测试或手工操作验证；任务并集覆盖 `proposal.md` 的 R1–R12 与 A1–A15。完成一个、验收一个、提交一个。

## T1 后端模块脚手架与运行基线

- 优先级：P0
- 前置依赖：无
- 涉及文件/模块：`onto/platform/pom.xml`、`onto/platform/onto_console/pom.xml`、`src/main/java/org/onto/console/ConsoleApplication.java`、`src/main/java/org/onto/console/ConsoleProperties.java`、`src/main/java/org/onto/console/web/{ApiException,ErrorCode,GlobalExceptionHandler}.java`、`src/main/resources/application.yml`、`src/test/java/...`
- 具体工作内容：新建 `onto_console` 模块并加入 platform 反应堆；引入 `spring-boot-starter-web` 与测试依赖；启动类监听 `127.0.0.1:7320`；绑定 `CONSOLE_PROFILE / CONSOLE_PORT / CONSOLE_REPO_ROOT / CONSOLE_SOURCE_ROOT / CONSOLE_RELOAD_ON_CHANGE / CONSOLE_EDIT_COMMIT / CONSOLE_TIMEOUT_MS / CONSOLE_GRAPH_LIMIT` 配置项及默认值；建立统一错误码与错误信封、全局异常处理骨架；不引入任何 SPARQL 端点或数据库客户端依赖。
- 完成标准：`mvn -q -pl onto_console -am package` 成功；`java -jar` 可启动且仅绑定回环地址；配置项可通过环境变量覆盖；单测覆盖默认值与错误信封序列化；仓库无新增 `.py`。
- 验证方式：运行 `mvn -pl onto_console -am test` 与 `mvn -pl onto_console -am package`；启动 jar 检查端口与日志。
- 是否可并行：否

## T2 TtlStore 与文件状态 / 重载

- 优先级：P0
- 前置依赖：T1
- 涉及文件/模块：`query/TtlStore.java`、`web/StatusController.java`、`web/ReloadController.java`、相关测试
- 具体工作内容：用 RDF4J 解析 TTL 到内存仓；对规范化 N-Triples 计算 SHA-256 指纹；维护 loadedAt、stale（磁盘哈希 ≠ 内存指纹）、worktreeDirty（Git 工作区）、parseError（含行列）；`GET /api/v1/status` 返回状态对象；`POST /api/v1/reload` 校验意图头并重建内存仓，失败保留旧仓并按 422 返回解析错误。
- 完成标准：`GET /status` 返回字段齐全且四态判定正确（正常 / 脏 / 已变更未重载 / 解析失败）；`POST /reload` 成功后指纹更新、失败时旧指纹保留且返回行列；无任何端点或数据库客户端依赖。
- 验证方式：单元测试构造正常、变更、坏语法 TTL 的临时文件；手工调用 status / reload。
- 是否可并行：否

## T3 Profile 加载、默认值合成与配置接口

- 优先级：P0
- 前置依赖：T1、T2
- 涉及文件/模块：`profile/{ProfileModel,ProfileLoader,ProfileRegistry,ProfileDefaults,ProfileConsistency,FieldDescriptor,TargetDef}.java`、`web/ProfileController.java`
- 具体工作内容：加载 YAML Profile；按「内置默认 < TTL 推导 < Profile 显式」合成生效配置；`source.file` 为唯一必填项；解析 `read{source:ttl}` 固定值并拒绝其他取值；对账（target.type 与 field.path 谓词存在、ref 指向已声明 target、前缀覆盖、factRelations / occurredAction / categories / edit.targets 合法）；对账失败返回 422 PROFILE_TTL_MISMATCH 定位到配置键；忽略并警告 gates/publish/baseline；`GET /api/v1/profile/config` 返回 `{key,value,source,default,editable,hint}`；`POST /api/v1/profile/discover` 只读扫描候选目标 / 字段 / 主前缀。
- 完成标准：仅含 `source.file` 的最小 Profile 可启动；显式声明 TTL 中不存在的类型、谓词或 ref 目标时返回 422 且响应含配置键；config 接口返回来源与默认值；discover 不写任何文件。
- 验证方式：JUnit 用例覆盖最小 Profile、冲突 Profile、非法 source 值、流程块忽略；接口手工调用。
- 是否可并行：否

## T4 字段描述符与 TemplateRegistry

- 优先级：P0
- 前置依赖：T3
- 涉及文件/模块：`query/TemplateRegistry.java`、`profile/FieldDescriptor.java`（完善）
- 具体工作内容：扫描 `queries.templatesDir`（缺失时仅用内置模板），按 `std/<verb>-<target>.rq` 约定加载模板；启动时做语法树校验，仅允许 SELECT / DESCRIBE / CONSTRUCT；模板缓存与版本指纹；字段描述符可选字段、默认值与筛选推断规则。
- 完成标准：含 INSERT / DELETE / LOAD 等非查询模板被拒绝；合法模板可加载并缓存；目录缺失时不报错；描述符缺省值（cardinality=one、filterable 推断）单测通过。
- 验证方式：JUnit 正反例测试；构造临时模板目录验证。
- 是否可并行：是（与 T5 可并行，但共享查询模型需先冻结接口）

## T5 查询协议骨架与 describe / list / get

- 优先级：P0
- 前置依赖：T3、T4
- 涉及文件/模块：`query/{QueryPlanner,LayerCatalog}.java`、`web/QueryController.java`、查询模型类
- 具体工作内容：实现 `POST /api/v1/query` 的请求校验（层键 / target / 描述符字段 / IRI 白名单）；`describe` 返回层名、目标列表、字段描述符、关系白名单、计数与可编辑标记；`list` 支持 select / where 过滤 / orderBy（含三态语义）/ 后端分页 / 返回 total；`get` 返回单资源全部描述符字段并批量补引用标签（避免 N+1）；结果归一化满足五条响应不变式；`meta` 含 source、fingerprint、worktreeDirty、stale、truncated、elapsedMs、profile、generatedAt；未绑定层返回空集或未启用标记而非错误。
- 完成标准：对参考 Profile 与测试 TTL，describe/list/get 返回结构一致；rows 键集合等于 schema 字段键；多值恒为数组；空结果为 `[]`；未知 target 返回 404 TARGET_NOT_FOUND，非法请求 400；超时路径返回 504。
- 验证方式：JUnit + Spring MVC 测试；手工 curl 示例见说明。
- 是否可并行：否

## T6 search / validate 与跨层检索

- 优先级：P1
- 前置依赖：T5
- 涉及文件/模块：`query/QueryPlanner.java`（扩展搜索与校验分支）、测试
- 具体工作内容：`search` 在 label、描述字段与判据文本上检索并支持结构化过滤；省略 layer 时跨层并行 list 合并、按层分组返回；`validate` 按层执行当前规则（L1 完整性、L2 命名与类型、L3 实例类型符合、L4 判据语法 / 迁移端点、L5 装配完整性与引用存在、L6 可追溯性），返回每条资源的「成立 / 不成立 / 不可判定 / —」；不可自动评估的判据标注「不可判定」，不臆造结论。
- 完成标准：六层 × 六能力的 36 组契约测试全部返回同一响应包结构（字段键一致、引用形状一致、空集不 500）；跨层搜索按层分组；validate 对构造的正反例给出正确状态。
- 验证方式：JUnit 契约测试套件（内嵌测试 TTL）。
- 是否可并行：否

## T7 前端工程脚手架与主框架

- 优先级：P0
- 前置依赖：T1（后端可运行）、T5（describe 可用）
- 涉及文件/模块：`onto/console/web/`（`package.json`、`vite.config.ts`、`index.html`、`src/main.ts`、`App.vue`、`src/api/*`、`src/router/*`、状态与主题样式）、构建产物复制到 `onto_console/src/main/resources/static/`
- 具体工作内容：初始化 Vue 3 + TypeScript + Vite 工程；开发代理 `/api` 到 `127.0.0.1:7320`；实现顶栏、左侧层导航（L1–L6、未启用灰显、计数）、主区（目标标签页 + 视图切换）、右侧抽屉容器与状态胶囊；状态四元组（layer / target / focus / view）与下钻、分页入 URL；构建脚本把 `dist` 同步到后端 static（PowerShell 或 npm 脚本，不使用 Python）。
- 完成标准：`npm run build` 成功且产物由后端 jar 同源访问；打开页面三区一栏可见，层导航与标签页来自 describe 接口；未启用层灰显不报错；直接访问带 URL 状态可复现。
- 验证方式：`npm run build`；启动 jar 后浏览器访问 `http://127.0.0.1:7320`；URL 复制 / 刷新验证。
- 是否可并行：否

## T8 表视图与详情抽屉（查看体验）

- 优先级：P0
- 前置依赖：T5、T6、T7
- 涉及文件/模块：`web/src/components/{SchemaTable,DetailDrawer,FilterChips,StatusPill}.vue` 等
- 具体工作内容：SchemaTable 完全由字段描述符生成列与控件：排序三态、按 datatype 生成筛选控件与 chips、后端分页与计数回显、列显隐、密度、列宽（本地偏好按 Profile + target 记忆）、行展开三块（完整字段 / 反向引用 / 校验状态）、引用芯片跳转、行尾菜单（复制 IRI / 复制链接 / 在图查看 / 编辑入口条件显示）；空态带下一步动作；Skeleton 加载；错误条含重试；DetailDrawer 展示 get 结果、反向引用、校验状态与「在图查看」。
- 完成标准：列与筛选全部来自 schema（前端无领域特判）；排序 / 筛选 / 翻页 / 列显隐 / 密度 / 行展开可用且 URL 可复现；空态与错误态含下一步动作；行展开含三块；Esc 关闭抽屉且保留选中；键盘 ↑↓ Enter Esc 走查通过。
- 验证方式：浏览器手工走查 + 组件 / 接口联调；对照 `layouts/01`、`layouts/03` 验收。
- 是否可并行：否

## T9 全局检索浮层与联动

- 优先级：P1
- 前置依赖：T6、T8
- 涉及文件/模块：`web/src/components/SearchPalette.vue`、路由联动逻辑
- 具体工作内容：顶栏搜索框与 `/`、`Ctrl+K` 唤起浮层；输入防抖 250 ms 调跨层 search；按层分组（每层最多 5 条 + 查看全部）；↑↓ Enter Esc 键盘操作；命中后按视图模式定位表行或以事实为根进入图视图；无结果与错误态。
- 完成标准：从任意页面 `/` 或 `Ctrl+K` 可达；命中 L3 事实可定位行或图根；键盘可完整操作；空结果不报错并保留输入。
- 验证方式：手工走查 + 接口日志核对防抖与请求参数。
- 是否可并行：否

## T10 三层图数据通道（neighbors plane=1/2/3）

- 优先级：P0
- 前置依赖：T5、T2
- 涉及文件/模块：`query/GraphService.java`、`QueryPlanner.java`（neighbors 分支）、测试
- 具体工作内容：plane=1 以事实为根返回实例图：事实—事实（factRelations，factHops 默认 1 可调 2）、事实—已发生行动（occurredAction.onFact）；超 fanout / nodes 折叠为聚合节点并置 `meta.truncated`；节点带 plane / layer / type，边带 predicate 与方向；plane=2 按 inspect 返回类目 `{key,label,count,sourceLayer}`：内置 8 类 + 兜底「其他」，`count=0` 不下发，不含摘要与正文，固定 1 跳，行动节点经 ofAction 一跳取动作定义；plane=3 返回类目条目（iri / label / sourceLayer / status），参数类目条目附 fields[]，超 itemsPerCategory 置 `meta.itemsTruncated`；未绑定 occurredAction 时只画事实网络、行动侧返回空态标记（不报错）；未绑定 fact 目标时返回「事实层未启用」；结果按「节点 IRI + 类目 + 规则集指纹」缓存。
- 完成标准：契约测试满足 A9 全部判据（含 occurredAction=null 与绑定两种形态的测试样本、L1 节点数为 0、空类目不下发、截断标记、缓存命中）。
- 验证方式：JUnit 契约测试 + 内嵌测试 TTL（含行动实例样例）。
- 是否可并行：否

## T11 图视图前端（GraphCanvas + CategoryPanel + 联动）

- 优先级：P1
- 前置依赖：T7、T8、T10
- 涉及文件/模块：`web/src/components/{GraphCanvas,CategoryPanel}.vue`、图布局与样式
- 具体工作内容：Cytoscape 画布实现缩放、平移、双击设根、适应画布、节点悬停高亮邻边与谓词、节点搜索定位居中、图例、超预算折叠提示；点击节点刷新 DetailDrawer 并拉取 plane=2；点击类目拉取 plane=3 明细（含加载更多、参数类目展开字段表）；未接入行动 / 未绑定事实 / 空关联给出对应空态；图 ↔ 表选中态与 URL 同步。
- 完成标准：三层下钻路径可用（节点 → 类目 → 明细）；画布操作齐全；空态与截断提示文字可见；表行「在图查看」焦点一致；URL 可复现。
- 验证方式：浏览器手工走查 + 对照 `layouts/02`。
- 是否可并行：否

## T12 轻量编辑后端（自检、补丁、写盘、提交）

- 优先级：P0
- 前置依赖：T2、T3、T5
- 涉及文件/模块：`edit/{EditService,SourceAdapter,TtlSectionAdapter,PatchEngine,SelfCheck,GitCommit}.java`、`web/EditController.java`、测试
- 具体工作内容：`POST /api/v1/edit` 请求模型与意图头校验；`edit.targets` 为空或目标不在其中、字段为 @id / 反向路径 / L1 元模型时返回 403 EDIT_DISABLED；`dryRun=true` 只做自检（整文件重解析 + 必填 / 类型 / 枚举 / 引用 / 唯一性）与块级补丁推演，返回 errors / warnings / diff 不写盘；`dryRun=false` 比对 `baseFingerprint`（不一致 409 STALE_FILE）、删除前检查反向引用（409 REF_IN_USE 附引用方）、新建检查标识唯一（409 ID_CONFLICT）、并发保存互斥（409 BUSY）；TTL 分段适配器定位段与资源块，仅改写 / 追加 / 删除目标块，保留 UTF-8、原行尾与末尾换行；等价兜底：补丁后重解析并与期望图做同构比较（忽略空白节点编号），不一致拒绝；写盘后可选 `git add <TTL> && git commit`（消息含 `<op> <target> <id>`），失败返回 502 GIT_FAILED 且文件已写盘；成功后重载内存仓返回新指纹。
- 完成标准：dryRun 文件字节不变；apply 后仅目标块变化、其余行逐字节相同；重解析通过、重载后新值可见、指纹更新；字段错误定位；引用阻断、指纹过期、标识冲突、互斥、未开启编辑分别返回约定错误码；commit=false 仅工作区变化，commit=true 生成一次提交且不 push。
- 验证方式：JUnit 覆盖 create / update / delete 正反例、字节等价、Git 临时仓库提交；接口集成测试。
- 是否可并行：否

## T13 编辑弹层与配置页前端

- 优先级：P1
- 前置依赖：T8、T12、T3
- 涉及文件/模块：`web/src/components/{EditDialog,ConfigPage}.vue`、配置接口对接
- 具体工作内容：EditDialog 由字段描述符生成表单（文本 / 长文本 / 数字 / 日期 / 枚举 / 引用选择器），「预览差异」调 dryRun 展示 diff / warnings / errors，错误定位字段并保留输入，「确认保存」调 apply，处理 409 / 422 / 502 各分支与删除确认输入、新建标识建议；保存成功局部刷新表格与抽屉并更新状态胶囊；ConfigPage 展示配置项与来源 / 默认值 / 说明，支持恢复默认、从 TTL 发现并确认、保存热加载，对账失败定位配置键；未开启编辑的目标不显示入口。
- 完成标准：可从行或抽屉打开编辑弹层完成预览 → 确认保存全流程；各错误在弹层内就地提示且不丢输入；配置页可完成发现 → 保存 → 热加载，对账失败定位到键。
- 验证方式：浏览器手工走查 + 对照 `layouts/04`、`layouts/05`。
- 是否可并行：否

## T14 演示 TTL、交付包与验收记录

- 优先级：P0
- 前置依赖：T7–T13
- 涉及文件/模块：`onto/console/demo/`（演示 TTL 与最小 Profile / 参考 Profile）、启动与健康检查脚本（PowerShell）、`onto/console/docs/acceptance.md`（验收记录）
- 具体工作内容：准备占位命名空间 `ex:` 的演示 TTL（覆盖 L1–L6、含行动实例样例与至少 50 条事实）与参考 Profile；补齐空态 / 错误态（坏 TTL 样例）；启动脚本与使用说明；按 §5.6 在演示样本上采集体验基线（首屏、单层 list 50 行 P95、get、首帧反馈、键盘走查、空态 / 错误态）；用第二份不同领域的 Profile 做零代码接入验证；静态检查源码 / 前端 / 默认配置无领域 IRI / 编号 / 计数常量，无 `.py` 与端点 / 数据库客户端依赖；填写验收记录。
- 完成标准：干净目录解压后启动即进入首屏表视图，搜索 / 表 / 图 / 编辑 / 配置全链路走通；A1–A15 逐项有实测结论并记录；两份 Profile 切换不改代码；仓库无 `.py`。
- 验证方式：按验收清单 A1–A15 逐项执行并记录；`git grep` 静态检查；性能采集记录。
- 是否可并行：否
