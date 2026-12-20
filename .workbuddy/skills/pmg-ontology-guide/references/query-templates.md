# Onto 定义库与实例库：已验证的 SPARQL 查询模板

所有查询都必须是**单条只读 SELECT**；服务端会拒绝 INSERT/DELETE/LOAD 等写语句，并在缺省时自动补 LIMIT。
响应结构：`onto_context` 返回 `bindings`（每条为 `{变量: {type, value}}`）与 `rowCount`；`onto_instances` 返回 `rows`（变量名到字符串的映射）、`rowCount` 并带 `regNo` 登记号。
优先使用 MCP 资源模板（`onto://queries/actions`、`onto://queries/action-fields`）作为查询原文；下列模板为已验证补充。

## 前缀

```sparql
PREFIX pm: <http://example.org/pmg#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
PREFIX sh: <http://www.w3.org/ns/shacl#>
```

## Q1 动作清单（名称与 IRI）

```sparql
PREFIX pm: <http://example.org/pmg#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
SELECT ?a ?label WHERE { ?a a pm:Action ; rdfs:label ?label } ORDER BY ?a
```

## Q2 某动作的参数族与前置形状

把 `pm:A-05` 换成动作清单模板（`resources/read onto://queries/actions` → `onto_context` 执行）返回的 `actionId` 对应 IRI。结果为每个（参数族 × 前置形状）一行；无前置形状时 `guard` 为空。

```sparql
PREFIX pm: <http://example.org/pmg#>
PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
SELECT ?action ?label ?family ?guard WHERE {
  ?action a pm:Action ; rdfs:label ?label ; pm:hasParameter ?family .
  OPTIONAL { ?action pm:guardedBy ?guard }
} ORDER BY ?action
```

## Q3 参数族的字段规格（路径、最小次数、说明）

```sparql
PREFIX pm: <http://example.org/pmg#>
PREFIX sh: <http://www.w3.org/ns/shacl#>
SELECT ?path ?minCount ?desc WHERE {
  pm:A-05 pm:hasParameter ?ps .
  ?ps sh:property ?prop .
  ?prop sh:path ?path ; sh:minCount ?minCount .
  OPTIONAL { ?prop sh:description ?desc }
} ORDER BY ?path
```

## Q4 实例库：项目身份与当前状态（按内部序号）

`projectId` 取 `?id`（内部序号），不要取 `?code`（业务编号，可空）。role-A 可查实例；其他角色可能返回 `no_permission`。

```sparql
PREFIX pm: <http://example.org/pmg#>
SELECT ?id ?code ?name ?sign ?milestone WHERE {
  ?p a pm:Project ; pm:serialId ?id .
  OPTIONAL { ?p pm:projectCode ?code }
  OPTIONAL { ?p pm:projectName ?name }
  OPTIONAL { ?p pm:signingState ?sign }
  OPTIONAL { ?p pm:milestone ?milestone }
} ORDER BY ?id LIMIT 5
```

## Q5 某项目的外部事实与事件线索（按内部序号）

当前示例数据的事件台账为空（`t_event` 0 行），该模板会返回 0 行而非报错；有事件写入后即返回记录。

```sparql
PREFIX pm: <http://example.org/pmg#>
SELECT ?id ?event ?type WHERE {
  ?p a pm:Project ; pm:serialId ?id ; pm:projectHasEvent ?event .
  ?event pm:eventType ?type .
} ORDER BY ?id LIMIT 20
```
