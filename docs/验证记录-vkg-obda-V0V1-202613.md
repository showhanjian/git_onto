# vkg.obda · V0/V1 验证记录

- 时间：2026-12-13 14:25
- 环境：GraphDB 10.8.0（容器 `graphdb-t1`，:7200），仓库 `pmg-vkg`（`graphdb:OntopRepository`，内置 Ontop 5.1.0）
- 数据源：MariaDB 11.8（容器 `pmg-mysql`，`pmg-net` 网络 `172.26.0.3:3306`），库 `pmg`
- 驱动：`/opt/graphdb/dist/lib/mysql-connector-j.jar`
- 映射：`graphdb/import/vkg.obda`（7 个 mapping：3 个属性 mapping + 4 个对象属性 mapping），覆盖 35 数据属性 + 4 对象属性
- 配置：`vkg.properties` → `jdbc:mysql://pmg-mysql:3306/pmg`，`serverTimezone=Asia/Shanghai`

---

## V0 — 映射加载与覆盖

### V0-1 语法与加载

| 检查 | 结果 |
|---|---|
| 首次加载（多行 target） | ❌ `missing '.' at '<EOF>'`，3 个属性 mapping 全部报错 |
| 修正后（target 单行） | ✅ 7/7 mapping 解析通过，`POST /rest/repositories/pmg-vkg/restart` → 202 |
| 仓库状态 | `INACTIVE`（Ontop 虚拟仓库常态，查询时按需初始化，非故障） |

**结论 1：Ontop 5.1.0 不接受多行 `target` 块。** 每个 mapping 的 `target` 必须写在一行内（`;` 分隔、`.` 结尾），`source` 亦按单行处理。这与 OBDA 规范文档的多行示例不一致，是实际实现的限制。

### V0-2 实例与谓词覆盖

| 检查 | 结果 |
|---|---|
| `:Project` 实例数 | **49**，与表内 49 行一致 |
| 项目侧谓词数 | **22** = 21 个数据属性 + `rdf:type`，无遗漏、无多余 |

逐属性三元组数与库内 `COUNT(非空)` 完全一致（抽样）：

| 属性 | 三元组 | 说明 |
|---|---|---|
| `:projectCode` / `:projectName` / `:signingState` / `:signingAmount` / `:signingDate` | 49 | 全量非空 |
| `:milestone` | 46 | 3 个商机为 NULL |
| `:signingTracking` | 21 | 28 行 NULL |
| `:acceptanceAmount` | 36 | 13 行 NULL |
| `:finalPaymentState` | 26 | 23 行 NULL |
| `:actualMeeting` | 29 | 20 行 NULL（本体注明可空） |

**结论 2：NULL 列不产生三元组，与本体「无值即无断言」的约定一致**；这也意味着 `0`（如验收额 0）会产生三元组，与 NULL 可区分。

### V0-3 35 个数据属性逐一执行

| 分组 | 属性数 | 失败 | 三元组 |
|---|---|---|---|
| `t_project` | 21 | 0 | 49 × 若干（见上表） |
| `t_event` | 7 | 0 | 0（表空） |
| `t_voucher` | 7 | 0 | 0（表空） |

**结论 3：全部 35 个 `skos:notation` 列名与映射一一对应，无列名拼写错误**（若列名不符，Ontop 会翻译失败返回 500）。

### V0-4 4 个对象属性执行

`projectHasEvent` / `projectHasDocument` / `credentialOfEvent` / `marksMilestone` 均可执行、返回 0 行，无重写错误。`marksMilestone` 的 `WHERE action_type = 'act-complete'` 已被推入 SQL。

### V0-5 数据类型

单项目（260385-1）全三元组类型核对：

| 属性 | 值 | 类型 |
|---|---|---|
| `:signingAmount` / `:workload` | 518100.00 / 22.00 | `xsd:decimal` |
| `:signingDate` / `:acceptanceDate` / `:actualMeeting` | 2026-01-01 | `xsd:date` |
| `:projectName` / `:demandDept` / `:signingTracking` | 数字智慧网金二期 | `xsd:string` |
| `:signingState` / `:acceptanceState` / `:finalPaymentState` / `:firstPaymentState` | `…#state-sign-signed` | IRI → 本体个体 |
| `:milestone` / `:projectType` | `…#ms-final` / `…#ptype-general` | IRI → 本体个体 |

**结论 4：状态列存个体本地名的设计成立**——`:{sign_state}` 模板直接拼出与本体完全一致的 IRI，无需 IF/CASE，映射保持单表可重写。含换行/全角标点的 `:acceptanceTracking` 也正常返回（Ontop 自动转义）。

---

## V1 — 精确查询

### V1-1 签约金额 > 1,000,000

```sparql
SELECT ?code ?name ?amt ?st WHERE {
  ?p a :Project ; :projectCode ?code ; :projectName ?name ;
     :signingAmount ?amt ; :signingState ?st .
  FILTER(?amt > 1000000)
}
```

| 项目编码 | 签约金额 | 状态 | 项目名称 |
|---|---|---|---|
| 260385-6 | 3,803,325.00 | signed | 分行信创改造二期 |
| 220385-25067 | 3,768,000.00 | signed | 2025年存量物理子系统云原生与信创改造 |

命中 2 项。金额比较下推为 SQL `WHERE sign_amount > 1000000`，未拉全表。

### V1-2 按里程碑分组

| milestone | 项目数 | 签约金额合计 |
|---|---|---|
| `ms-final`（尾款） | 17 | 4,978,575.00 |
| `ms-first`（首付） | 17 | 8,776,650.00 |
| `ms-accept`（验收） | 11 | 5,754,150.00 |
| `ms-sign`（签约） | 1 | 200,175.00 |
| 无（未签约） | 3 | 777,150.00 |

自洽校验：4,978,575 + 8,776,650 + 5,754,150 + 200,175 = **19,709,550**；+ 777,150 = **20,486,700.00**，与源表签约总额分毫一致。

### V1-3 「未签约项目」——暴露闸门①缺陷

| 写法 | 结果 |
|---|---|
| `FILTER NOT EXISTS { ?p :milestone ?m }` | ❌ **HTTP 500**：`The expression Exists ... is not supported yet!` |
| `OPTIONAL { ?p :milestone ?m } FILTER(!BOUND(?m))` | ✅ 3 行（BIZ-2026-01/02/03，均为 `state-sign-unsigned`） |

**结论 5（重要）：Ontop 5.1.0 不支持 `FILTER NOT EXISTS` / `EXISTS` 的重写，查询直接 500。** 否定/缺失类查询必须改写为 `OPTIONAL + FILTER(!BOUND(?x))`。这是 T2 闸门①「可重写性」的真实约束，必须写入 Agent 的查询生成规范，否则 Agent 自由生成的否定条件会整条失效。

### V1-4 其他能力

| 能力 | 结果 |
|---|---|
| `VALUES ?code { "260385-1" "260385-6" }` | ✅ 正常，按多值过滤 |
| `COUNT / SUM / GROUP BY / ORDER BY` | ✅ 正常（V1-2 即聚合结果） |
| `FILTER(?w > 100)` 数值比较 | ✅ 命中 2 项 |
| 状态 IRI 作过滤条件 | ✅ `:finalPaymentState :state-final-paid` 可用 |

---

## 已修正的映射问题清单

| # | 问题 | 修正 |
|---|---|---|
| 1 | 多行 `target` 解析失败 | 7 个 mapping 全部改为单行 target |
| 2 | `jdbc.password` 为占位值 `probe` | 改为实际密码 |
| 3 | `jdbc.url` 用 `host.docker.internal` | 改为同网络别名 `pmg-mysql:3306`，并补 `useSSL=false`、`allowPublicKeyRetrieval=true`、`serverTimezone=Asia/Shanghai` |
| 4 | 旧映射用不存在的 `:projectNo` 谓词 | 改为本体实际存在的 `:projectCode` |

## 尚未验证（依赖表2 / 表3）

| 项 | 阻塞原因 |
|---|---|
| 4 个对象属性的**数据**正确性 | `t_event`、`t_voucher` 均 0 行 |
| `marksMilestone` 的 `act-complete` 过滤效果 | 同上 |
| 多跳路径（V2）`Project → Event → Voucher` | 同上 |

## 产物

- 映射：`graphdb/import/vkg.obda`（7 mapping，单行 target）
- 配置：`graphdb/import/vkg.properties`
- 容器内：`/root/graphdb-import/{vkg.obda,vkg.properties,vkg-onto.ttl}`
