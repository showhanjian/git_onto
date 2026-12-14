# -*- coding: utf-8 -*-
"""ETL：项目信息表（表1）-> pmg.t_project

来源：.sheet-materials/20261213_1405/projects-raw.csv（由 xlsx「项目信息」A1:V50 只读导出）
目标：pmg.t_project（21 列，严格对齐 skos:notation）
输出：graphdb/sql/03-seed-t-project.sql

映射规则（v1，2026-12-13 确认）
1  项目编码 -> project_code；占位值“商机”3 行改写为 BIZ-2026-01..03（IRI 安全字符）
2  项目名称 -> project_name
3  需求分类 -> demand_dept（原值直存 14 类；本体无“需求分类”属性，语义偏差见对齐文档）
4  工作量   -> workload（源单位为“人月”，非人天）
5  project_type 无源 -> 统一 ptype-general
6  milestone 无源 -> 按已完成状态取最深节点：final>accept>first>sign
7  完成/计划 -> 状态个体：signed/passed/paid 与 unsigned/pending/unpaid；空 -> NULL
8  5 个日期列文本 yyyy-mm-dd -> date；空 -> NULL
9  4 个金额列 -> decimal(14,2)；0 与 NULL 区分保留
10 未入库：补记、备注、毛利率（v4 无对应属性）
"""
import csv
import decimal
import pathlib
import sys
import collections

SRC = pathlib.Path(r"D:/My_play/业务本体mcp研究/.sheet-materials/20261213_1405/projects-raw.csv")
OUT = pathlib.Path(r"D:/My_play/业务本体mcp研究/graphdb/sql/03-seed-t-project.sql")

D = decimal.Decimal


def num(v):
    v = (v or "").strip().replace(",", "")
    if not v:
        return None
    return str(D(v).quantize(D("0.01")))


def date(v):
    v = (v or "").strip()
    return v or None


def text(v):
    v = (v or "").strip()
    return v or None


def sql(v):
    if v is None:
        return "NULL"
    return "'" + v.replace("\\", "\\\\").replace("'", "''") + "'"


SIGN = {"完成": "state-sign-signed", "计划": "state-sign-unsigned"}
ACCEPT = {"完成": "state-accept-passed", "计划": "state-accept-pending"}
FIRST = {"完成": "state-first-paid", "计划": "state-first-unpaid"}
FINAL = {"完成": "state-final-paid", "计划": "state-final-unpaid"}

rows = list(csv.DictReader(open(SRC, encoding="utf-8-sig")))
if len(rows) != 49:
    sys.exit(f"行数异常：{len(rows)}，预期 49")

records = []
biz = 0
for i, r in enumerate(rows, start=2):
    code = r["项目编码"].strip()
    if code == "商机":
        biz += 1
        code = f"BIZ-2026-{biz:02d}"
    sign = SIGN.get(r["签约状态"].strip())
    acc = ACCEPT.get(r["验收状态"].strip())
    fir = FIRST.get(r["首付状态"].strip())
    fin = FINAL.get(r["尾款状态"].strip())
    if sign is None:
        sys.exit(f"第{i}行签约状态无法映射：{r['签约状态']!r}")

    if fin == "state-final-paid":
        ms = "ms-final"
    elif acc == "state-accept-passed":
        ms = "ms-accept"
    elif fir == "state-first-paid":
        ms = "ms-first"
    elif sign == "state-sign-signed":
        ms = "ms-sign"
    else:
        ms = None

    records.append([
        code, text(r["项目名称"]), text(r["需求分类"]), num(r["工作量"]),
        "ptype-general", ms,
        sign, num(r["签约金额"]), date(r["签约日期"]), text(r["签约跟踪"]),
        fir, num(r["首付金额"]), date(r["首付日期"]),
        acc, num(r["验收金额"]), date(r["验收日期"]), date(r["实际上会"]), text(r["验收跟踪"]),
        fin, num(r["尾款金额"]), date(r["尾款日期"]),
    ])

codes = [x[0] for x in records]
dup = [c for c, n in collections.Counter(codes).items() if n > 1]
if dup:
    sys.exit(f"project_code 重复：{dup}")

cols = ("project_code, project_name, demand_dept, workload, project_type, milestone, "
        "sign_state, sign_amount, sign_date, sign_tracking, "
        "first_state, first_amount, first_date, "
        "accept_state, accept_amount, accept_date, actual_meeting, accept_tracking, "
        "final_state, final_amount, final_date")

values = ",\n  ".join("(" + ", ".join(sql(v) for v in rec) + ")" for rec in records)

OUT.write_text(
    "-- 自动生成：graphdb/etl/01-import-project.py\n"
    "-- 源：.sheet-materials/20261213_1405/projects-raw.csv（项目信息 A1:V50，49 行）\n"
    "-- 目标：pmg.t_project；重复执行前先清空（DELETE，避免 FK 阻止 TRUNCATE）\n"
    "SET NAMES utf8mb4;\n"
    "DELETE FROM t_project;\n"
    f"INSERT INTO t_project ({cols}) VALUES\n  {values};\n",
    encoding="utf-8",
)


def stat(idx):
    return collections.Counter((str(rec[idx]) if rec[idx] is not None else "NULL") for rec in records)


print(f"records={len(records)} 商机改写={biz}")
for name, idx in [("sign", 6), ("first", 10), ("accept", 13), ("final", 18), ("milestone", 5)]:
    print(f"{name}: {dict(stat(idx))}")
for name, idx in [("sign_amount", 7), ("first_amount", 11), ("accept_amount", 14), ("final_amount", 19)]:
    s = sum(D(rec[idx]) for rec in records if rec[idx] is not None)
    n = sum(1 for rec in records if rec[idx] is not None)
    print(f"{name}: sum={s.quantize(D('0.01'))} rows={n}")
print(f"NULL sign_tracking={sum(1 for r in records if r[9] is None)} "
      f"NULL accept_tracking={sum(1 for r in records if r[17] is None)}")
print(f"written -> {OUT} ({OUT.stat().st_size} bytes)")
