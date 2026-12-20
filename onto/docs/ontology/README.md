# 本体建模与查询资产（onto/docs/ontology）

本目录收录本体建模期资产，归入 `onto/` 后不再散落在仓库根目录。

| 项 | 说明 |
|---|---|
| `项目管理本体建模方法论.html` | 建模方法论 |
| `项目管理本体建模方案.html`、`数据对齐-项目信息表-v1.md` | 业务本体建模方案与数据对齐 |
| `generate_v4.py` | v4 骨架生成器（建模过程参考）：只产出 `pmg-ontology-v4.generated.ttl`（697 行早期基线，缺 `pm:deprecated` 字段标记），**不得覆盖权威定义源** |
| `sparql/` | 14 条验收/首付场景 SPARQL 查询模板（q1–q13 + q4b，含 README 与示例数据 `sample-acceptance.ttl`），Protégé/Sesame 兼容写法 |
| `protege ontology101学习指南.pdf` | 建模工具学习资料 |
| `_build/` | 建模方法论构建产物（不入库） |

**权威本体定义源**：`onto/conf/pmg-ontology-v4.ttl`（703 行，含 `pm:deprecated`，sha256 `4c6de6ff…`）。运行期重载（`onto/scripts/reload.ps1`）与 Ontop VKG（`onto/app/Ontop.xml`）都指向它。
