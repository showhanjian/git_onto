# -*- coding: utf-8 -*-
"""按《项目管理本体建模方案》生成 v4 TTL 骨架，并做语法/引用闭合自检。"""
import io, re, os

NS = "http://example.org/pmg#"

# ---------- 事实层：3 类 ----------
classes = ["Project", "Event", "Voucher"]

# 元类（文档未显式声明，生成所需）
meta_classes = {
    "Action": "行动层的动作声明",
    "Transition": "状态迁移边",
    "ParameterSet": "动作参数族",
}

# 值域类（owl:oneOf 集合，供 rdfs:range 使用）
value_classes = {
    "MilestoneValue": ["ms-sign", "ms-first", "ms-accept", "ms-final"],
    "SigningStateValue": ["state-sign-unsigned", "state-sign-signed", "state-sign-void"],
    "FirstPaymentStateValue": ["state-first-unpaid", "state-first-paid"],
    "AcceptanceStateValue": ["state-accept-pending", "state-accept-passed"],
    "FinalPaymentStateValue": ["state-final-unpaid", "state-final-paid"],
    "ProjectTypeValue": ["ptype-entrust", "ptype-general"],
    "EventTypeValue": ["evt-sign", "evt-accept", "evt-first", "evt-final", "evt-report"],
    "ActionTypeValue": ["act-register", "act-modify", "act-complete", "act-void"],
    "VoucherTypeValue": ["vtype-contract", "vtype-acceptance", "vtype-first-invoice",
                          "vtype-final-invoice", "vtype-report"],
    "StageValue": ["stage-sign", "stage-first", "stage-accept", "stage-final", "stage-report"],
    "RoleValue": ["role-A", "role-B", "role-C", "role-system"],
}

# ---------- 数据属性：名 -> (range, label, alt, src, note) ----------
dp = [
    ("serialId", "xsd:integer", "内部序号", "序号、ID", "t_project.id", "系统分配，唯一索引；实例 IRI 依据"),
    ("projectCode", "xsd:string", "项目编号", "项目号、业务编号", "t_project.project_code",
     "业务编号，可空；非空唯一；签约完成必填"),
    ("projectName", "xsd:string", "项目名称", "", "t_project.project_name", "必填，支持中文"),
    ("demandDept", "xsd:string", "需求部门", "需求方", "t_project.demand_dept", ""),
    ("workload", "xsd:decimal", "工作量", "人天", "t_project.workload", "TODO 整数/小数待定"),
    ("projectType", "pm:ProjectTypeValue", "项目类型", "", "t_project.project_type", "委托/一般"),
    ("milestone", "pm:MilestoneValue", "项目里程碑", "节点、阶段", "t_project.milestone", ""),
    ("signingState", "pm:SigningStateValue", "签约状态", "合同状态", "t_project.sign_state", ""),
    ("signingAmount", "xsd:decimal", "签约金额", "合同额", "t_project.sign_amount", ""),
    ("signingDate", "xsd:date", "签约日期", "", "t_project.sign_date", ""),
    ("signingTracking", "xsd:string", "签约跟踪信息", "跟踪情况", "t_project.sign_tracking", "当前快照，非事件汇总"),
    ("firstPaymentState", "pm:FirstPaymentStateValue", "首付状态", "预付款状态", "t_project.first_state", ""),
    ("firstPaymentAmount", "xsd:decimal", "首付金额", "预付款额", "t_project.first_amount", ""),
    ("firstPaymentDate", "xsd:date", "首付日期", "", "t_project.first_date", "TODO 是否即到账日"),
    ("acceptanceState", "pm:AcceptanceStateValue", "验收状态", "", "t_project.accept_state", ""),
    ("acceptanceAmount", "xsd:decimal", "验收金额", "", "t_project.accept_amount", "委托项目可为 0"),
    ("acceptanceDate", "xsd:date", "验收日期", "", "t_project.accept_date", ""),
    ("actualMeeting", "xsd:date", "实际上会", "上会情况", "t_project.actual_meeting", "可空，空则不判先后"),
    ("acceptanceTracking", "xsd:string", "验收跟踪信息", "", "t_project.accept_tracking", "当前快照"),
    ("finalPaymentState", "pm:FinalPaymentStateValue", "尾款状态", "验收款状态", "t_project.final_state", ""),
    ("finalPaymentAmount", "xsd:decimal", "尾款金额", "", "t_project.final_amount", ""),
    ("finalPaymentDate", "xsd:date", "尾款日期", "", "t_project.final_date", "TODO 是否即到账日"),
    ("eventNo", "xsd:string", "事件编号", "流水号", "t_event.event_no", "TODO 递增整数或字符串"),
    ("eventType", "pm:EventTypeValue", "事件类型", "", "t_event.event_type", "必填，据以推导作用属性组"),
    ("actionType", "pm:ActionTypeValue", "动作", "", "t_event.action_type", "登记/变更/完成/作废"),
    ("occurredAt", "xsd:dateTime", "发生时间", "", "t_event.occurred_at", ""),
    ("operatorId", "xsd:string", "操作者", "经办人", "t_event.operator_id", ""),
    ("beforeValue", "xsd:string", "变更前值", "", "t_event.before_value", "TODO 无字段名，字段歧义"),
    ("afterValue", "xsd:string", "变更后值", "", "t_event.after_value", "TODO 无字段名，字段歧义"),
    ("voucherNo", "xsd:string", "凭证编号", "", "t_voucher.voucher_no", "项目号+事件流水号+序号"),
    ("voucherType", "pm:VoucherTypeValue", "凭证类型", "", "t_voucher.voucher_type", ""),
    ("fileUrl", "xsd:anyURI", "文件地址", "", "t_voucher.file_url", ""),
    ("mimeType", "xsd:string", "媒体类型", "", "t_voucher.mime_type", "标准 MIME"),
    ("fileName", "xsd:string", "名称", "", "t_voucher.file_name", ""),
    ("uploaderId", "xsd:string", "上传人", "", "t_voucher.uploader_id", ""),
    ("belongsStage", "pm:StageValue", "归属阶段", "", "t_voucher.belongs_stage", "TODO 取值个体文档未定义，暂建 4 个"),
]
assert len(dp) == 36, len(dp)

# ---------- 对象属性 ----------
op = [
    ("projectHasDocument", "pm:Project", "pm:Voucher", "项目 → 凭证", "凭证直挂项目"),
    ("credentialOfEvent", "pm:Voucher", "pm:Event", "凭证 → 事件", "必填，回答哪次动作产生"),
    ("projectHasEvent", "pm:Project", "pm:Event", "项目 → 事件", "账与流水分离"),
    ("marksMilestone", "pm:Event", "pm:Project", "事件 → 项目", "完成类事件留痕里程碑"),
]

# ---------- 取值个体 ----------
individuals = {}  # name -> (class, label)
for cls, items in value_classes.items():
    if cls == "StageValue":
        continue
    for it in items:
        pass
labels_val = {
    "ms-sign": ("MilestoneValue", "签约"), "ms-first": ("MilestoneValue", "首付"),
    "ms-accept": ("MilestoneValue", "验收"), "ms-final": ("MilestoneValue", "尾款"),
    "state-sign-unsigned": ("SigningStateValue", "未签约"), "state-sign-signed": ("SigningStateValue", "已签约"),
    "state-sign-void": ("SigningStateValue", "已作废"),
    "state-first-unpaid": ("FirstPaymentStateValue", "未收款"), "state-first-paid": ("FirstPaymentStateValue", "已收款"),
    "state-accept-pending": ("AcceptanceStateValue", "未验收"), "state-accept-passed": ("AcceptanceStateValue", "已验收"),
    "state-final-unpaid": ("FinalPaymentStateValue", "未收款"), "state-final-paid": ("FinalPaymentStateValue", "已收款"),
    "ptype-entrust": ("ProjectTypeValue", "委托"), "ptype-general": ("ProjectTypeValue", "一般"),
    "evt-sign": ("EventTypeValue", "签约"), "evt-accept": ("EventTypeValue", "验收"),
    "evt-first": ("EventTypeValue", "首款"), "evt-final": ("EventTypeValue", "尾款"),
    "evt-report": ("EventTypeValue", "报告"),
    "act-register": ("ActionTypeValue", "登记"), "act-modify": ("ActionTypeValue", "变更"),
    "act-complete": ("ActionTypeValue", "完成"), "act-void": ("ActionTypeValue", "作废"),
    "vtype-contract": ("VoucherTypeValue", "合同订单"), "vtype-acceptance": ("VoucherTypeValue", "验收报告"),
    "vtype-first-invoice": ("VoucherTypeValue", "首付发票"), "vtype-final-invoice": ("VoucherTypeValue", "尾款发票"),
    "vtype-report": ("VoucherTypeValue", "报告"),
    "stage-sign": ("StageValue", "签约阶段"), "stage-first": ("StageValue", "首付阶段"),
    "stage-accept": ("StageValue", "验收阶段"), "stage-final": ("StageValue", "尾款阶段"),
    "stage-report": ("StageValue", "报告阶段"),
    "role-A": ("RoleValue", "项目负责人"), "role-B": ("RoleValue", "管理者"),
    "role-C": ("RoleValue", "出纳"), "role-system": ("RoleValue", "系统"),
}
# 38 = 文档口径 34（13 状态 + 2 类型 + 5 事件类型 + 4 事件动作 + 5 凭证类型 + 5 归属阶段）+ 4 角色
assert len(labels_val) == 38, len(labels_val)

# ---------- 迁移 T1-T8 ----------
trans = [
    ("T1", "milestone", "ms-sign", "ms-first", "A-04"),
    ("T2", "milestone", "ms-first", "ms-accept", "A-08"),
    ("T3", "milestone", "ms-accept", "ms-final", "A-10"),
    ("T4", "signingState", "state-sign-unsigned", "state-sign-signed", "A-04"),
    ("T5", "signingState", "state-sign-unsigned", "state-sign-void", "A-03"),
    ("T6", "firstPaymentState", "state-first-unpaid", "state-first-paid", "A-07"),
    ("T7", "acceptanceState", "state-accept-pending", "state-accept-passed", "A-10"),
    ("T8", "finalPaymentState", "state-final-unpaid", "state-final-paid", "A-13"),
]

# ---------- 动作 A-01..A-17 ----------
# (id, 名称, 策略, 前置形状, 迁移, 参数族, 幂等键, hitl)
acts = [
    ("A-01", "签约登记", "role-A", ["shape-code-unique"], [], "sign-register", "{projectId}:sign",
     ("true", "before_commit", "role-A", "录入项目名称、签约字段、合同订单", "approve|reject", "PT24H", "reject", "abort")),
    ("A-02", "签约变更", "role-A", ["shape-sign-exists"], [], "change", "{requestId}",
     ("conditional", "before_commit", "role-B", "变更的金额/日期/跟踪信息", "approve|edit", "PT24H", "reject", "abort")),
    ("A-03", "签约作废", "role-A", ["shape-sign-unsigned"], ["T5"], "void", "{projectId}:void",
     ("true", "before_commit", "role-B", "一次性授权码、删除确认", "approve|reject", "PT24H", "reject", "abort")),
    ("A-04", "签约完成", "role-A", ["shape-sign-unsigned", "shape-voucher-contract"], ["T4", "T1"], "complete",
     "{projectId}:sign:complete",
     ("true", "before_commit", "role-B", "项目信息确认单", "approve|reject|edit", "PT24H", "reject", "abort")),
    ("A-05", "首付登记", "role-C", ["shape-milestone-in-first-accept-final", "shape-first-absent"], [], "register",
     "{projectId}:first",
     ("conditional", "before_commit", "role-C", "金额/日期/发票", "approve|reject", "PT24H", "reject", "abort")),
    ("A-06", "首付变更", "role-C", ["shape-first-unpaid"], [], "change", "{requestId}",
     ("true", "before_commit", "role-C", "金额/日期/替换发票", "approve|edit", "PT24H", "reject", "abort")),
    ("A-07", "首付完成", "role-C", ["shape-first-unpaid", "shape-voucher-first-invoice"], ["T6"], "complete",
     "{projectId}:first:complete",
     ("true", "before_commit", "role-A", "流水号+到账日", "approve|reject", "PT24H", "reject", "abort")),
    ("A-08", "验收登记", "role-A", ["shape-milestone-first", "shape-accept-absent"], ["T2"],
     "register", "{projectId}:accept",
     ("true", "before_commit", "role-A", "验收金额/日期/上会/报告", "approve|edit", "PT24H", "reject", "abort")),
    ("A-09", "验收变更", "role-A", ["shape-accept-pending"], [], "change", "{requestId}",
     ("true", "before_commit", "role-A", "变更的金额/日期/上会/替换报告", "approve|edit", "PT24H", "reject", "abort")),
    ("A-10", "验收完成", "role-A", ["shape-accept-pending", "shape-voucher-acceptance"], ["T7", "T3"], "complete", "{projectId}:accept:complete",
     ("true", "before_commit", "role-B", "验收结论、委托项目 0 标注", "approve|reject|edit", "PT24H", "reject", "abort")),
    ("A-11", "尾款登记", "role-C", ["shape-milestone-final", "shape-final-absent"], [], "register",
     "{projectId}:final",
     ("conditional", "before_commit", "role-C", "金额/日期/发票", "approve|reject", "PT24H", "reject", "abort")),
    ("A-12", "尾款变更", "role-C", ["shape-final-unpaid"], [], "change", "{requestId}",
     ("true", "before_commit", "role-C", "金额/日期/替换发票", "approve|edit", "PT24H", "reject", "abort")),
    ("A-13", "尾款完成", "role-C", ["shape-final-unpaid", "shape-voucher-final-invoice"], ["T8"],
     "complete", "{projectId}:final:complete",
     ("true", "before_commit", "role-A", "流水号+到账日", "approve|reject", "PT24H", "reject", "abort")),
    ("A-14", "SPARQL 查询", "role-A,B,C", [], [], "query", None,
     ("false", "before_commit", "", "", "approve|reject", "PT24H", "reject", "abort")),
    ("A-15", "季度报告（写 evt-report 事件）", "role-B", [], [], "report", "{projectId}:{reportType}:{period}",
     ("true", "after_commit", "role-B", "报告口径", "approve|edit", "PT24H", "reject", "abort")),
    ("A-16", "年度报告（写 evt-report 事件）", "role-B", [], [], "report", "{projectId}:{reportType}:{period}",
     ("true", "after_commit", "role-B", "报告口径", "approve|edit", "PT24H", "reject", "abort")),
    ("A-17", "邮件发送", "role-B", ["shape-voucher-report"], [], "email", "{messageId}",
     ("true", "before_execute", "role-B", "收件人与报告", "approve|reject", "PT24H", "reject", "abort")),
]
assert len(acts) == 17

# ---------- 形状：5 业务规则 + 17 动作前置，每个都带 targetClass 与 sh:message ----------
def P(path, msg, datatype=None, pattern=None, minc=None, maxc=None, inlist=None, has=None):
    return {"path": path, "msg": msg, "datatype": datatype, "pattern": pattern,
            "minc": minc, "maxc": maxc, "in": inlist, "has": has}

def missing(vtype):
    return ("SELECT $this WHERE {\n"
            "      FILTER NOT EXISTS { $this pm:projectHasDocument ?d .\n"
            "                          ?d pm:voucherType pm:%s } }" % vtype)

def duplicated(vtype):
    return ("SELECT $this WHERE {\n"
            "      $this pm:projectHasDocument ?d1 , ?d2 .\n"
            "      ?d1 pm:voucherType pm:%s .\n"
            "      ?d2 pm:voucherType pm:%s .\n"
            "      FILTER (?d1 != ?d2) }" % (vtype, vtype))

shapes = [
    # ---- 业务规则形状（按类圈定，5 个） ----
    {"id": "shape-amount", "label": "金额规则", "target": "pm:Project", "sparl": [
        ("签约金额须大于 0", "SELECT $this WHERE { $this pm:signingAmount ?a . FILTER (?a <= 0) }"),
        ("首付金额不得为负", "SELECT $this WHERE { $this pm:firstPaymentAmount ?f . FILTER (?f < 0) }"),
        ("尾款金额不得为负", "SELECT $this WHERE { $this pm:finalPaymentAmount ?v . FILTER (?v < 0) }"),
        ("一般项目验收金额须大于 0", "SELECT $this WHERE { $this pm:projectType pm:ptype-general .\n"
                                  "      $this pm:acceptanceAmount ?ac . FILTER (?ac <= 0) }"),
    ]},
    {"id": "shape-date-order", "label": "收款日期规则", "target": "pm:Project", "sparl": [
        ("尾款日期早于验收日期", "SELECT $this WHERE { $this pm:acceptanceDate ?ad ; pm:finalPaymentDate ?fd .\n"
                              "      FILTER (?fd < ?ad) }"),
        ("首付已收款但缺收款日期", "SELECT $this WHERE { $this pm:firstPaymentState pm:state-first-paid .\n"
                              "      FILTER NOT EXISTS { $this pm:firstPaymentDate ?d } }"),
        ("尾款已收款但缺收款日期", "SELECT $this WHERE { $this pm:finalPaymentState pm:state-final-paid .\n"
                              "      FILTER NOT EXISTS { $this pm:finalPaymentDate ?d } }"),
    ]},
    {"id": "shape-accept-date", "label": "上会日期规则", "target": "pm:Project", "sparl": [
        ("实际上会日期早于验收日期", "SELECT $this WHERE { $this pm:acceptanceDate ?ad ; pm:actualMeeting ?m .\n"
                                "      FILTER (?m < ?ad) }"),
    ]},
    {"id": "shape-voucher", "label": "凭证字段规则", "target": "pm:Voucher", "props": [
        P("fileUrl", "文件地址缺失或不合法", datatype="xsd:anyURI", minc=1),
        P("mimeType", "MIME 缺失或格式非法", datatype="xsd:string", minc=1,
          pattern="^[A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+$"),
        P("fileName", "文件名称缺失", datatype="xsd:string", minc=1),
        P("uploaderId", "上传人缺失", datatype="xsd:string", minc=1),
        P("belongsStage", "归属阶段缺失或不在值域内", minc=1,
          inlist=["stage-sign", "stage-first", "stage-accept", "stage-final", "stage-report"]),
    ]},
    {"id": "shape-event", "label": "事件归属规则", "target": "pm:Event",
     "props": [P("eventType", "事件类型缺失或不在值域内", minc=1,
                 inlist=["evt-sign", "evt-accept", "evt-first", "evt-final", "evt-report"])],
     "sparl": [
        ("变更类事件缺变更前值或后值", "SELECT $this WHERE { $this pm:actionType pm:act-modify .\n"
                                "      OPTIONAL { $this pm:beforeValue ?b }\n"
                                "      OPTIONAL { $this pm:afterValue ?a }\n"
                                "      FILTER (!BOUND(?b) || !BOUND(?a)) }"),
    ]},
    # ---- 动作前置形状（按阶段 × 条件，17 个） ----
    {"id": "shape-code-unique", "label": "项目编号唯一", "target": "pm:Project", "sparl": [
        ("项目编号重复", "SELECT $this WHERE { $this pm:projectCode ?c .\n"
                    "      ?other pm:projectCode ?c . FILTER (?other != $this) }"),
    ]},
    {"id": "shape-sign-code-required", "label": "已签约项目须有编号", "target": "pm:Project", "sparl": [
        ("已签约但项目编号为空", "SELECT $this WHERE { $this pm:signingState pm:state-sign-signed .\n"
                           "      OPTIONAL { $this pm:projectCode ?c }\n"
                           "      FILTER (!BOUND(?c) || ?c = \"\") }"),
    ]},
    {"id": "shape-sign-exists", "label": "签约信息已建档", "target": "pm:Project",
     "props": [P("signingState", "签约信息尚未建档", minc=1)]},
    {"id": "shape-sign-unsigned", "label": "签约状态为未签约", "target": "pm:Project",
     "props": [P("signingState", "签约状态不是未签约", has="state-sign-unsigned")]},
    {"id": "shape-voucher-contract", "label": "合同订单已挂且唯一", "target": "pm:Project", "sparl": [
        ("合同订单缺失", missing("vtype-contract")),
        ("合同订单多于 1 份", duplicated("vtype-contract")),
    ]},
    {"id": "shape-milestone-in-first-accept-final", "label": "里程碑已到首付及以后", "target": "pm:Project",
     "props": [P("milestone", "里程碑尚未推进到首付及以后", minc=1,
                 inlist=["ms-first", "ms-accept", "ms-final"])]},
    {"id": "shape-first-absent", "label": "首付信息未建档", "target": "pm:Project",
     "props": [P("firstPaymentState", "首付信息已存在，不能重复登记", maxc=0)]},
    {"id": "shape-first-unpaid", "label": "首付状态为未收款", "target": "pm:Project",
     "props": [P("firstPaymentState", "首付状态不是未收款", has="state-first-unpaid")]},
    {"id": "shape-voucher-first-invoice", "label": "首付发票已挂", "target": "pm:Project",
     "sparl": [("首付发票缺失或未挂到该项目", missing("vtype-first-invoice"))]},
    {"id": "shape-milestone-first", "label": "里程碑为首付", "target": "pm:Project",
     "props": [P("milestone", "里程碑不是首付", has="ms-first")]},
    {"id": "shape-accept-absent", "label": "验收信息未建档", "target": "pm:Project",
     "props": [P("acceptanceState", "验收信息已存在，不能重复登记", maxc=0)]},
    {"id": "shape-accept-pending", "label": "验收状态为未验收", "target": "pm:Project",
     "props": [P("acceptanceState", "验收状态不是未验收", has="state-accept-pending")]},
    {"id": "shape-voucher-acceptance", "label": "验收报告已挂且唯一", "target": "pm:Project", "sparl": [
        ("验收报告缺失", missing("vtype-acceptance")),
        ("验收报告多于 1 份", duplicated("vtype-acceptance")),
    ]},
    {"id": "shape-milestone-final", "label": "里程碑为尾款", "target": "pm:Project",
     "props": [P("milestone", "里程碑不是尾款", has="ms-final")]},
    {"id": "shape-final-absent", "label": "尾款信息未建档", "target": "pm:Project",
     "props": [P("finalPaymentState", "尾款信息已存在，不能重复登记", maxc=0)]},
    {"id": "shape-final-unpaid", "label": "尾款状态为未收款", "target": "pm:Project",
     "props": [P("finalPaymentState", "尾款状态不是未收款", has="state-final-unpaid")]},
    {"id": "shape-voucher-final-invoice", "label": "尾款发票已挂", "target": "pm:Project",
     "sparl": [("尾款发票缺失或未挂到该项目", missing("vtype-final-invoice"))]},
    {"id": "shape-voucher-report", "label": "报告凭证已挂", "target": "pm:Project",
     "sparl": [("报告凭证缺失或未挂到该项目", missing("vtype-report"))]},
]
assert len(shapes) == 23, len(shapes)

# 角色串 "role-A,B,C" -> [role-A, role-B, role-C]
def roles_of(v):
    out = []
    for x in v.split(","):
        x = x.strip()
        if not x:
            continue
        out.append(x if x.startswith("role-") else "role-" + x)
    return out

# ---------- 输出 ----------
out = []
w = out.append
w("@prefix pm:  <%s> ." % NS)
w("@prefix sh:  <http://www.w3.org/ns/shacl#> .")
w("@prefix owl: <http://www.w3.org/2002/07/owl#> .")
w("@prefix rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> .")
w("@prefix rdfs: <http://www.w3.org/2000/01/rdf-schema#> .")
w("@prefix xsd: <http://www.w3.org/2001/XMLSchema#> .")
w("@prefix skos: <http://www.w3.org/2004/02/skos/core#> .")
w("@prefix odrl: <http://www.w3.org/ns/odrl/2/> .")
w("@prefix hitl: <http://example.org/pmg/hitl#> .")
w("@prefix dcterms: <http://purl.org/dc/terms/> .")
w("")
w("<http://example.org/pmg> a owl:Ontology ;")
w('  dcterms:title "项目交付收款管理本体"@zh ;')
w('  dcterms:description "事实 / 事理 / 行动三层：事实 3 类 / 4 对象属性 / 36 数据属性；事理 8 迁移 / 34 取值个体 / 23 形状（6 业务 + 17 前置）；行动 17 动作 / 17 策略 / 8 参数族。"@zh ;')
w('  owl:versionInfo "4.0.0" .')
w("")
w("# ============ 元类 ============")
for c, d in meta_classes.items():
    w("pm:%s a owl:Class ; rdfs:label \"%s\"@zh ; skos:definition \"%s\"@zh ." % (c, c, d))
    w("")
w("# ============ 装配谓词（元层；域值域在此补齐） ============")
meta_props = [
    ("appliesTo", "owl:ObjectProperty", "pm:Action", "owl:Class", "行动 → 事实：动作作用于哪类业务对象"),
    ("guardedBy", "owl:ObjectProperty", "pm:Action", "sh:NodeShape", "行动 → 事理：执行前跑哪条形状"),
    ("triggersTransition", "owl:ObjectProperty", "pm:Action", "pm:Transition", "行动 → 事理：触发哪条迁移"),
    ("hasParameter", "owl:ObjectProperty", "pm:Action", "pm:ParameterSet", "行动 → 工具：参数族"),
    ("hasPolicy", "owl:ObjectProperty", "pm:Action", "odrl:Set", "行动 → 策略（odrl:Set）"),
    ("idempotencyKey", "owl:DatatypeProperty", "pm:Action", "xsd:string", "行动 → 工具：幂等键模板"),
    ("appliesToProperty", "owl:ObjectProperty", "pm:Transition", "owl:DatatypeProperty", "迁移 → 事实：作用于哪个属性"),
    ("fromState", "owl:ObjectProperty", "pm:Transition", "owl:Thing", "迁移：前值（取值个体）"),
    ("toState", "owl:ObjectProperty", "pm:Transition", "owl:Thing", "迁移：后值（取值个体）"),
    ("onAction", "owl:ObjectProperty", "pm:Transition", "pm:Action", "迁移：由哪个动作触发"),
]
for name, typ, dom, rng, d in meta_props:
    w("pm:%s a %s ; rdfs:domain %s ; rdfs:range %s ; skos:definition \"%s\"@zh ." % (name, typ, dom, rng, d))
w("")
w("# ============ 事实层：3 类 ============")
w("pm:Project a owl:Class ; rdfs:label \"项目\"@zh ; skos:altLabel \"项目信息\"@zh .")
w("pm:Event a owl:Class ; rdfs:label \"事件\"@zh ; skos:definition \"只增不改的动作流水\"@zh .")
w("pm:Voucher a owl:Class ; rdfs:label \"凭证\"@zh ; skos:definition \"事件的结果物\"@zh .")
w("")
w("# ============ 值域类 ============")
for cls, items in value_classes.items():
    w("pm:%s a owl:Class ; owl:oneOf ( %s ) ." % (cls, " ".join("pm:" + i for i in items)))
w("")
w("# ============ 数据属性（按所属类补 rdfs:domain） ============")
dp_domain = {}
for n in ["serialId", "projectCode", "projectName", "demandDept", "workload", "projectType", "milestone",
          "signingState", "signingAmount", "signingDate", "signingTracking",
          "firstPaymentState", "firstPaymentAmount", "firstPaymentDate",
          "acceptanceState", "acceptanceAmount", "acceptanceDate", "actualMeeting", "acceptanceTracking",
          "finalPaymentState", "finalPaymentAmount", "finalPaymentDate"]:
    dp_domain[n] = "pm:Project"
for n in ["eventNo", "eventType", "actionType", "occurredAt", "operatorId", "beforeValue", "afterValue"]:
    dp_domain[n] = "pm:Event"
for n in ["voucherNo", "voucherType", "fileUrl", "mimeType", "fileName", "uploaderId", "belongsStage"]:
    dp_domain[n] = "pm:Voucher"
assert len(dp_domain) == len(dp), (len(dp_domain), len(dp))
for name, rng, lab, alt, src, note in dp:
    s = ("pm:%s a owl:DatatypeProperty ; rdfs:label \"%s\"@zh ; rdfs:domain %s ; rdfs:range %s ; skos:notation \"%s\""
         % (name, lab, dp_domain[name], rng, src))
    if alt:
        s += " ; skos:altLabel \"%s\"@zh" % alt
    if note:
        s += " ; skos:note \"%s\"@zh" % note
    w(s + " .")
w("")
w("# ============ 对象属性 ============")
for name, dom, rng, lab, note in op:
    w("pm:%s a owl:ObjectProperty ; rdfs:label \"%s\"@zh ; rdfs:domain %s ; rdfs:range %s ; skos:definition \"%s\"@zh ."
      % (name, lab, dom, rng, note))
w("")
w("# ============ 取值个体 ============")
for name, (cls, lab) in labels_val.items():
    w("pm:%s a pm:%s , owl:NamedIndividual ; rdfs:label \"%s\"@zh ." % (name, cls, lab))
w("")
w("# ============ 状态迁移 ============")
for t, prop, f, to, a in trans:
    w("pm:%s a pm:Transition ; pm:appliesToProperty pm:%s ; pm:fromState pm:%s ; pm:toState pm:%s ; pm:onAction pm:%s ."
      % (t, prop, f, to, a))
w("")
w("# ============ 参数族（SHACL PropertyShape 表达入参，工具可直接生成 JSON Schema） ============")
params = {
    "sign-register": [("projectName", "xsd:string", 1, None, "项目名称（支持中文）"),
                      ("stage", "pm:StageValue", 1, ["pm:stage-sign", "pm:stage-first", "pm:stage-accept", "pm:stage-final"], "阶段"),
                      ("projectCode", "xsd:string", 0, None, "项目编号，可空；签约完成时必填"),
                      ("amount", "xsd:decimal", 0, None, "人工路径必填"),
                      ("date", "xsd:date", 0, None, "人工路径必填"),
                      ("trackingInfo", "xsd:string", 0, None, "仅签约/验收有属性"),
                      ("voucherId", "xsd:string", 0, None, "凭证 IRI")],
    "register": [("projectId", "xsd:string", 1, None, "项目内部序号（或实例 IRI）"),
                 ("stage", "pm:StageValue", 1, ["pm:stage-sign", "pm:stage-first", "pm:stage-accept", "pm:stage-final"], "阶段"),
                 ("amount", "xsd:decimal", 0, None, "人工路径必填"),
                 ("date", "xsd:date", 0, None, "人工路径必填"),
                 ("trackingInfo", "xsd:string", 0, None, "仅签约/验收有属性"),
                 ("voucherId", "xsd:string", 0, None, "凭证 IRI")],
    "change": [("requestId", "xsd:string", 1, None, "幂等键"),
               ("projectId", "xsd:string", 1, None, "项目内部序号（或实例 IRI）"),
               ("stage", "pm:StageValue", 1, ["pm:stage-sign", "pm:stage-first", "pm:stage-accept", "pm:stage-final"], "阶段"),
               ("changes", "xsd:string", 1, None, "字段→新值；TODO 结构化 object 待定"),
               ("voucherId", "xsd:string", 0, None, "替换凭证")],
    "complete": [("projectId", "xsd:string", 1, None, "项目内部序号（或实例 IRI）"),
                 ("stage", "pm:StageValue", 1, ["pm:stage-sign", "pm:stage-first", "pm:stage-accept", "pm:stage-final"], "阶段"),
                 ("amount", "xsd:decimal", 1, None, "完成金额"),
                 ("date", "xsd:date", 1, None, "完成日期"),
                 ("voucherId", "xsd:string", 1, None, "必备凭证"),
                 ("projectCode", "xsd:string", 0, None, "签约完成必填；其他阶段忽略"),
                 ("bankRef", "xsd:string", 0, None, "到账流水，仅回执"),
                 ("approver", "xsd:string", 0, None, "hitl:required=true 时必填且≠operator")],
    "void": [("projectId", "xsd:string", 1, None, "项目内部序号（或实例 IRI）"),
             ("authCode", "xsd:string", 1, None, "一次性授权码")],
    "query": [("sparql", "xsd:string", 1, None, "只读 SPARQL")],
    "report": [("projectId", "xsd:string", 1, None, "报告所属项目"),
               ("reportType", "xsd:string", 1, ["quarterly", "annual"], "报告类型"),
               ("period", "xsd:string", 1, None, "周期，如 2026Q3"),
               ("format", "xsd:string", 0, ["pdf", "xlsx"], "输出格式")],
    "email": [("reportId", "xsd:string", 1, None, "报告凭证 IRI"),
              ("to", "xsd:string", 1, None, "收件人数组；TODO 多值"),
              ("subject", "xsd:string", 0, None, "主题")],
}
param_props = []
for fam, plist in params.items():
    parts = ["pm:params-%s a pm:ParameterSet ; rdfs:label \"%s族参数\"@zh" % (fam, {
        "sign-register": "签约登记", "register": "登记", "change": "变更", "complete": "完成", "void": "作废",
        "query": "查询", "report": "报表", "email": "邮件"}[fam])]
    pshapes = []
    for idx, (pname, ptype, req, enum, note) in enumerate(plist, 1):
        prop = "param-%s" % pname
        param_props.append(prop)
        q = ["sh:path pm:%s" % prop]
        if enum:
            q.append("sh:in ( %s )" % " ".join(e if e.startswith("pm:") else '"%s"' % e for e in enum))
        else:
            q.append("sh:datatype %s" % ptype)
        q.append("sh:minCount %d" % req)
        q.append("sh:order %d" % idx)
        if note:
            q.append('sh:description "%s"@zh' % note)
        pshapes.append("[ " + " ; ".join(q) + " ]")
    parts.append("sh:property " + " ,\n    ".join(pshapes))
    w(" ;\n  ".join(parts) + " .")
    w("")
for prop in sorted(set(param_props)):
    w("pm:%s a rdf:Property ." % prop)
w("")

w("# ============ 形状：5 业务规则 + 17 动作前置 =============")
for sp_ in shapes:
    head = ["pm:%s a sh:NodeShape" % sp_["id"],
            'rdfs:label "%s"@zh' % sp_["label"],
            "sh:targetClass %s" % sp_["target"]]
    blocks = []
    for pr in sp_.get("props", []):
        q = ["sh:path pm:%s" % pr["path"]]
        if pr["datatype"]:
            q.append("sh:datatype %s" % pr["datatype"])
        if pr["pattern"]:
            q.append('sh:pattern "%s"' % pr["pattern"])
        if pr["minc"] is not None:
            q.append("sh:minCount %d" % pr["minc"])
        if pr["maxc"] is not None:
            q.append("sh:maxCount %d" % pr["maxc"])
        if pr["in"]:
            q.append("sh:in ( %s )" % " ".join("pm:" + v for v in pr["in"]))
        if pr["has"]:
            q.append("sh:hasValue pm:%s" % pr["has"])
        q.append('sh:message "%s"@zh' % pr["msg"])
        blocks.append("[ " + " ;\n      ".join(q) + " ]")
    if blocks:
        head.append("sh:property " + " ,\n    ".join(blocks))
    sblocks = []
    for msg, sel in sp_.get("sparl", []):
        sblocks.append('[ sh:message "%s"@zh ;\n    sh:select """%s""" ]' % (msg, sel))
    if sblocks:
        head.append("sh:sparql " + " ,\n    ".join(sblocks))
    if sp_["id"] in ("shape-amount", "shape-date-order", "shape-accept-date", "shape-voucher", "shape-event", "shape-sign-code-required"):
        head.append('skos:note "业务规则形状：按 sh:targetClass 执行，不挂 :guardedBy"@zh')
    w(" ;\n  ".join(head) + " .")
    w("")
w("# ============ 动作契约 ============")
for aid, name, role, gs, ts, pf, key, h in acts:
    parts = ["pm:%s a pm:Action ; rdfs:label \"%s\"@zh" % (aid, name)]
    parts.append("pm:appliesTo pm:Project")
    if role.startswith("role-"):
        parts.append("pm:hasPolicy pm:policy-%s" % aid.replace("-", ""))
    else:
        parts.append("pm:hasPolicy pm:policy-%s" % aid.replace("-", ""))
    if gs:
        parts.append("pm:guardedBy " + " , ".join("pm:" + g for g in gs))
    if ts:
        parts.append("pm:triggersTransition " + " , ".join("pm:" + t for t in ts))
    parts.append("pm:hasParameter pm:params-%s" % pf)
    if key:
        parts.append('pm:idempotencyKey "%s"' % key)
    hreq, hpt, hactor, hinput, hdec, hto, hon, hrej = h
    parts.append('hitl:required "%s"' % hreq)
    parts.append('hitl:point "%s"' % hpt)
    if hactor:
        parts.append("hitl:actor " + " , ".join("pm:" + r for r in roles_of(hactor)))
    parts.append('hitl:input "%s"' % hinput)
    parts.append('hitl:decision "%s"' % hdec)
    parts.append('hitl:timeout "%s"' % hto)
    parts.append('hitl:on_timeout "%s"' % hon)
    parts.append('hitl:on_reject "%s"' % hrej)
    w(" ;\n  ".join(parts) + " .")
    w("")
w("# ============ ODRL 策略 =============")
for aid, name, role, gs, ts, pf, key, h in acts:
    pid = "policy-%s" % aid.replace("-", "")
    perm_roles = roles_of(role)
    blocks = ["odrl:permission [ odrl:assignee pm:%s ; odrl:action pm:%s ; odrl:target pm:Project ]"
              % (r, aid) for r in perm_roles]
    hreq, hpt, hactor, hinput, hdec, hto, hon, hrej = h
    if hreq in ("true", "conditional") and hactor and hactor not in perm_roles:
        blocks.append("odrl:prohibition [ odrl:assignee pm:%s ; odrl:action pm:%s ; odrl:target pm:Project ]"
                      % (hactor, aid))
    if aid == "A-03":
        blocks.append("odrl:duty [ odrl:assignee pm:role-B ; odrl:action pm:issueAuthCode ; odrl:target pm:Project ]")
    w("pm:%s a odrl:Set ;\n  %s ." % (pid, " ;\n  ".join(blocks)))
    w("")

w("# ============ HITL 参数声明 =============")
for p in ["required", "point", "actor", "input", "decision", "timeout", "on_timeout", "on_reject"]:
    w("hitl:%s a rdf:Property ; rdfs:label \"%s\"@zh ." % (p, p))
w("")
w("# 授权码签发（A-03 的 ODRL 义务动作，不是业务动作，不计入 17 个动作）")
w('pm:issueAuthCode a odrl:Action ; rdfs:label "签发一次性授权码"@zh .')
w("")
text = "\n".join(out)

# ---------- 自检 ----------
# 1) 括号与语句终止
depth = 0
stmt_open = False
bad = []
for ln, line in enumerate(text.splitlines(), 1):
    # 去注释
    raw = line
    q = line.find("#")
    if q >= 0 and '"' not in line[:q]:
        line = line[:q]
    for ch in line:
        if ch in "([":
            depth += 1
        elif ch in ")]":
            depth -= 1
    if depth < 0:
        bad.append((ln, "unbalanced close"))
    s = line.strip()
    if s.endswith(".") or s.endswith(";") or s.endswith('"""') or s == "":
        stmt_open = False
if depth != 0:
    bad.append((0, "depth=%d" % depth))

# 2) 前缀均已声明
# 去掉 IRI 字面与字符串，避免 "http:"、"{projectId}:sign:complete" 之类误判为前缀
_t = re.sub(r"<[^>]*>", "", text)
_t = re.sub(r'"(?:[^"\\]|\\.)*"', "", _t)
_t = re.sub(r"#[^\n]*", "", _t)
declared = set(re.findall(r"@prefix\s+(\w*):", text))
used = set(re.findall(r"(?<![@\w])(\w+):", _t))
known = {"pm", "sh", "owl", "rdf", "rdfs", "xsd", "skos", "odrl", "hitl", "dcterms"}
undeclared = [p for p in used if p and p not in declared and p not in known]

# 3) 本地 IRI 引用闭合
defined = set(re.findall(r"^pm:([A-Za-z0-9_-]+)\s", text, re.M))
refs = set(re.findall(r"pm:([A-Za-z0-9_-]+)", text))
refs |= set(re.findall(r"\bpm:([A-Za-z0-9_-]+)", text))
missing = sorted(r for r in refs if r not in defined)
# 过滤属性名（在 dp/op 中定义的也算已定义）
propnames = {d[0] for d in dp} | {o[0] for o in op} | set(meta_classes) | set(value_classes) | set(classes)
missing = [m for m in missing if m not in propnames]

# 4) 统计
n_triple = len(re.findall(r"^\S", text, re.M))
print("lines:", text.count("\n"))
print("classes:", len(classes) + len(meta_classes) + len(value_classes))
print("datatype props:", len(dp), "object props:", len(op))
print("individuals:", len(labels_val))
print("transitions:", len(trans), "actions:", len(acts), "policies:", len(acts), "shapes:", len(shapes))
print("unbalanced:", bad or "none")
print("undeclared prefixes:", undeclared or "none")
print("missing pm refs:", missing or "none")

io.open(os.path.join(os.path.dirname(__file__), "pmg-ontology-v4.ttl"), "w",
        encoding="utf-8", newline="\n").write(text)
print("written")
