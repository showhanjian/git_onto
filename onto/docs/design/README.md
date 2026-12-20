# 设计文档区（onto/docs/design）

本目录收录原仓库根 `docs/` 下的方案、设计与原型记录，均随工程归入 `onto/`。**现行系统的权威文档**仍是 `onto/docs/` 下的《部署手册》《运行手册》《MCP宿主配置说明》与 `技术设计-业务本体平台详细设计.html`；本目录用于追溯设计依据。

| 分类 | 文件 | 状态 |
|---|---|---|
| 总体方案 | `操作本体技术方案.html`（一条链 / 两条读取路径 / T1–T3） | 概念方案，承载引擎已于 N2 改为 Fuseki 5.6 + Ontop 5.1 + MySQL 5.7 |
| 迁移方案 | `迁移实施方案_Jena_Fuseki_Ontop_Java17_Windows.html`、`GraphDB替换评估_Jena_Fuseki_Ontop.html` | N1/N2 依据；现行落地方案见 `../migration/` |
| 架构分析 | `整体架构设计-多图版.html`、`整体架构设计-基于代码分析.md` | Phase-1 原型（Python + GraphDB）历史依据，文首已标现状说明 |
| T2 二级设计 | `T2-闸门设计-v3-输入SPARQL-两道闸门.md`、`T2-闸门设计-可授权与可追责-v1.md` | 已落地（onto-instances 200 上限、A-14 许可、审计哈希链） |
| T3 三级设计 | `T3-动力层外部接口实现设计-v1.md`、`T3-流程设计-v1-四维简化.md`、`T3-流程设计-v2-卡片式交互.md`、`T3-实现与实测记录-v1-20261214.md` | 已落地（onto-actions 三闸门、HITL 卡片、forward 回执） |
| 原型记录 | `验收记录-原型-v1.md`、`验证记录-vkg-obda-V0V1-202613.md`、`变更说明-*.md` | 历史验收证据 |
| Phase-1 SDD | `phase1/{proposal,design,tasks,project_rules}.md` | 原型期规范，保留历史原貌 |
| 方案备份 | `archive/业务本体融合技术方案_备份_*.html` | 历史版本快照 |

> 迁移工程的实施/验收记录：`../migration/`；本体建模资产：`../ontology/`。
