# -*- coding: utf-8 -*-
"""统一 MCP 工具层：把 T1 / T2 / T3 三个服务暴露给宿主 Agent（stdio / 换行分隔 JSON-RPC 2.0）

启动（写进宿主配置的 command）：
    python graphdb/mcp_server.py
前置：T1 :7301（python graphdb/t1/t1_service.py）
      T2 :7302（python graphdb/t2/t2_service.py）
      T3 :7303（python graphdb/t3/api.py）

六个工具，全部是后端 HTTP 的薄适配，本层不含任何判定：
    发现类（走 T1 / T2）
      pmg_context       查定义库（动作、角色、规则、形状、字段规格等本体定义）
      pmg_instances     查实例库（业务数据投影，带登记留痕与角色准入）
    执行类（走 T3）
      pmg_act           发起动作；参数不足或需确认时返回卡，需宿主渲染后走 pmg_card_submit
      pmg_cards         只读卡片：op=list 列出我的开放卡 / op=view 取单卡视图（读合并）
      pmg_card_submit   卡片回填（提交 fields，可带 _confirm=true 表示确认）
      pmg_card_cancel   取消卡片（归属人本人，幂等）

  HITL 四卡片工具收敛为「读合并 + 写分离」：两个只读工具（开放卡列表 / 单卡视图）合并为
  pmg_cards（op 判别），两个写工具（submit / cancel）保持独立——互斥语义与独立 description
  是防误用护栏，且各自 required 精确，不合并。

两个资源（发现模板，经 resources/read 取回后由 pmg_context 执行）：
      pmg://queries/actions        动作清单：动作编号 / 中文名 / 角色 / 参数族 / 闸门 / HITL
      pmg://queries/action-fields  字段规格：某参数族的字段名 / 类型 / 必填 / 枚举 / 顺序

设计口径：
  · 工具只做「发现 / 转发」，授权与参数校验仍在服务端与本体，工具层不复制规则；
  · 能力发现不再由独立工具承担：Agent 读 resources 取查询模板，用 pmg_context 查同一份本体定义，
    与 T3 闸门同源（同一 pmg-def 定义库），本体改口径无需改工具层；
  · 身份一律 operatorId + tokenJti，角色由服务端按令牌解析，不接受请求体自报；
  · stdout 只走协议，日志一律 stderr，避免污染 JSON-RPC 流；
  · 协议错误与业务错误分离：业务拒绝走 result.isError=true（保留 code），
    工具不存在 → -32601，参数缺失 → -32602。
"""

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

T3_BASE = os.environ.get("T3_BASE", "http://127.0.0.1:7303")
T1_BASE = os.environ.get("T1_BASE", "http://127.0.0.1:7301")
T2_BASE = os.environ.get("T2_BASE", "http://127.0.0.1:7302")

PROTOCOL = "2024-11-05"
SERVER_INFO = {"name": "pmg-ontology-tools", "version": "1.3.0"}

HERE = os.path.dirname(os.path.abspath(__file__))
QUERIES_DIR = os.path.join(HERE, "queries")

# 发现模板：resources/read 直接回读 queries/*.rq 原文，Agent 用 pmg_context 执行。
# 与 T3 闸门共读 pmg-def 定义库，同源一致。
RESOURCES = [
    {"uri": "pmg://queries/actions", "name": "动作清单查询模板",
     "description": "规划阶段用：全部可执行动作编号 / 中文名 / 允许与禁止角色 / 参数族 / "
                    "前置形状 / HITL 要求。取回原文作为 pmg_context 的单条 sparql 入参执行。",
     "mimeType": "application/sparql-query", "file": "actions.rq"},
    {"uri": "pmg://queries/action-fields", "name": "字段规格查询模板",
     "description": "调用阶段用：某参数族的字段名 / 中文说明 / 类型 / 必填 / 枚举 / 顺序。"
                    "执行前把模板中 FILTER 里的 A-05 替换为目标动作编号，再用 pmg_context 执行。",
     "mimeType": "application/sparql-query", "file": "action-fields.rq"},
]
RESOURCE_BY_URI = {r["uri"]: r for r in RESOURCES}

HINT_T3 = "请先启动受控行动：python graphdb/t3/api.py"
HINT_T1 = "请先启动语义供给服务：python graphdb/t1/t1_service.py"
HINT_T2 = "请先启动实例查询服务：python graphdb/t2/t2_service.py"


def http(base, path, body=None, method=None, timeout=30, hint=""):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(base + path, data=data,
                                 method=method or ("POST" if data else "GET"),
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"status": "rejected", "code": "non_json",
                            "raw": raw.decode("utf-8", "ignore")[:300]}
    except Exception as e:
        return 0, {"status": "error", "code": "service_unreachable",
                   "detail": str(e)[:200], "hint": hint}


def emit(obj):
    sys.stdout.buffer.write((json.dumps(obj, ensure_ascii=False) + "\n").encode("utf-8"))
    sys.stdout.buffer.flush()


def log_err(msg):
    sys.stderr.write("[mcp] %s\n" % msg)
    sys.stderr.flush()


def text_result(obj, is_error=False, note=None):
    body = obj if isinstance(obj, str) else json.dumps(obj, ensure_ascii=False, indent=2)
    if note:
        body = note + "\n" + body
    return {"content": [{"type": "text", "text": body}], "isError": is_error}


def read_resource(uri):
    """按 URI 读取查询模板原文；未知 URI 返回 None。"""
    r = RESOURCE_BY_URI.get(uri)
    if not r:
        return None
    path = os.path.join(QUERIES_DIR, r["file"])
    with open(path, encoding="utf-8") as f:
        return f.read()


def rows_note(obj, label):
    if not isinstance(obj, dict) or "rowCount" not in obj:
        return None
    extra = ""
    if obj.get("regNo"):
        extra = "，登记号 %s" % obj["regNo"]
    return "%s：%s 行，%s ms%s" % (label, obj.get("rowCount"),
                                  obj.get("elapsedMs"), extra)


TOOLS = [
    {
        "name": "pmg_context",
        "description": "查定义库（本体自身）：动作定义、角色与禁止关系、闸门规则、参数形状。"
                       "只读单条 SELECT；用于回答「有哪些动作 / 某角色能做什么 / 某动作的前置条件」这类问题。",
        "inputSchema": {"type": "object",
                        "properties": {
                            "sparql": {"type": "string",
                                       "description": "单条只读 SPARQL SELECT；未写 LIMIT 由服务端补"}},
                        "required": ["sparql"], "additionalProperties": False},
    },
    {
        "name": "pmg_instances",
        "description": "查实例库（业务数据经 Ontop 投影出的虚拟图）：项目、合同、付款等对象。"
                       "运行时先登记查询事件、再按令牌解析角色做本体准入、最后下推执行；"
                       "被拒也会留痕并返回登记号。",
        "inputSchema": {"type": "object",
                        "properties": {
                            "sparql": {"type": "string", "description": "单条只读 SPARQL SELECT"},
                            "operatorId": {"type": "string", "description": "操作者标识（工号）"},
                            "tokenJti": {"type": "string",
                                         "description": "令牌标识；角色由服务端按令牌解析"}},
                        "required": ["sparql", "operatorId", "tokenJti"],
                        "additionalProperties": False},
    },
    {
        "name": "pmg_act",
        "description": "发起一个业务动作（Action_Control）。参数齐全且无需确认时直接执行并返回回执；"
                       "缺字段或需人工确认时返回 status=need_input 的卡片（cardId/title/fields/actions），"
                       "应把卡片交给用户补入或确认，再调 pmg_card_submit。",
        "inputSchema": {"type": "object",
                        "properties": {
                            "actionId": {"type": "string", "description": "A-01..A-13"},
                            "operatorId": {"type": "string", "description": "操作者标识（工号）"},
                            "tokenJti": {"type": "string",
                                         "description": "令牌标识；角色由服务端按令牌解析，不接受角色自报"},
                            "params": {"type": "object",
                                       "description": "业务参数，键名见 resources pmg://queries/action-fields 的 field 列"}},
                        "required": ["actionId", "operatorId", "tokenJti", "params"],
                        "additionalProperties": False},
    },
    {
        "name": "pmg_cards",
        "description": "只读 HITL 卡片，按 op 二选一：op=list 列出某人当前仍开放的卡片（有签发、无消费/取消、"
                       "未过期），宿主重启或换端后用 op=view 恢复未完成的交互；op=view 按 cardId 取单卡完整视图"
                       "（state/title/fields 当前值/缺失项/过期剩余秒/可用操作）。本工具不写任何数据。",
        "inputSchema": {"type": "object",
                        "properties": {
                            "op": {"type": "string", "enum": ["list", "view"],
                                   "description": "list=按 operatorId 列开放卡；view=按 cardId 取单卡视图"},
                            "operatorId": {"type": "string", "description": "op=list 时必填，操作者工号"},
                            "cardId": {"type": "string", "description": "op=view 时必填"},
                            "limit": {"type": "integer", "minimum": 1, "maximum": 100,
                                      "description": "op=list 时可选，默认 20"}},
                        "required": ["op"], "additionalProperties": False},
    },
    {
        "name": "pmg_card_submit",
        "description": "提交卡片：把用户补入或确认的字段回填。确认卡需 fields 带 _confirm=true。"
                       "提交后受控行动会重跑参数与前置闸门，通过才执行外部调用。",
        "inputSchema": {"type": "object",
                        "properties": {
                            "actionId": {"type": "string"},
                            "cardId": {"type": "string"},
                            "operatorId": {"type": "string"},
                            "tokenJti": {"type": "string",
                                         "description": "令牌标识；角色由服务端解析"},
                            "fields": {"type": "object",
                                       "description": "补入字段；确认卡用 {\"_confirm\": true}"}},
                        "required": ["actionId", "cardId", "operatorId", "tokenJti", "fields"],
                        "additionalProperties": False},
    },
    {
        "name": "pmg_card_cancel",
        "description": "取消一张卡片（用户关闭/放弃）。只撤卡，不写业务数据、不调外部；归属人本人可撤，幂等。",
        "inputSchema": {"type": "object",
                        "properties": {
                            "actionId": {"type": "string"},
                            "cardId": {"type": "string"},
                            "operatorId": {"type": "string"},
                            "tokenJti": {"type": "string",
                                         "description": "令牌标识；角色由服务端解析"},
                            "reason": {"type": "string"}},
                        "required": ["actionId", "cardId", "operatorId", "tokenJti"],
                        "additionalProperties": False},
    },
]

TOOL_NAMES = [t["name"] for t in TOOLS]
REQUIRED = {t["name"]: list(t["inputSchema"].get("required") or []) for t in TOOLS}


class RpcError(Exception):
    def __init__(self, code, message):
        Exception.__init__(self, message)
        self.code = code
        self.message = message


def op(operator_id, token_jti):
    """身份只传令牌：角色由服务端按 tokenJti 解析（请求体 roles 一律不认）。"""
    return {"id": operator_id, "tokenJti": token_jti}


def call_tool(name, args):
    if name == "pmg_context":
        st, obj = http(T1_BASE, "/context", {"sparql": args["sparql"]}, hint=HINT_T1)
        return text_result(obj, is_error=st >= 400, note=rows_note(obj, "定义库"))
        # 4xx/5xx 保留服务端 code：query_empty / query_not_select / query_not_single /
        # query_invalid / timeout / dependency_unavailable

    if name == "pmg_instances":
        st, obj = http(T2_BASE, "/instances",
                       {"sparql": args["sparql"],
                        "operatorId": args.get("operatorId"),
                        "tokenJti": args.get("tokenJti")}, hint=HINT_T2)
        note = rows_note(obj, "实例库")
        if st == 403:
            note = "该角色无权查实例（登记 %s 已留痕）" % obj.get("regNo")
        elif st == 401 and not note:
            note = "身份无法解析（令牌或操作者不匹配）"
        return text_result(obj, is_error=st >= 400, note=note)

    if name == "pmg_act":
        st, obj = http(T3_BASE, "/pmg/kinetic/v1/actions/" + args["actionId"],
                       {"operator": op(args.get("operatorId"), args.get("tokenJti")),
                        "params": args.get("params") or {}}, hint=HINT_T3)
        if st == 200 and obj.get("status") == "need_input":
            return text_result(obj, note="需要人工：请渲染卡片（%s），用户补入/确认后调 pmg_card_submit。"
                                % obj.get("title"))
        return text_result(obj, is_error=st >= 400,
                           note=None if st < 400 else "动作被拒（%s）：%s" % (st, obj.get("code")))

    if name == "pmg_cards":
        card_op = args.get("op")
        if card_op not in ("list", "view"):
            raise RpcError(-32602, "pmg_cards: op must be 'list' or 'view'")
        if card_op == "list":
            if not args.get("operatorId"):
                raise RpcError(-32602, "pmg_cards: op=list requires operatorId")
            st, obj = http(T3_BASE, "/pmg/kinetic/v1/cards?state=open&operator=%s&limit=%s"
                           % (urllib.parse.quote(args["operatorId"]),
                              int(args.get("limit") or 20)), hint=HINT_T3)
        else:  # view
            if not args.get("cardId"):
                raise RpcError(-32602, "pmg_cards: op=view requires cardId")
            st, obj = http(T3_BASE, "/pmg/kinetic/v1/cards/" + args["cardId"], hint=HINT_T3)
        return text_result(obj, is_error=st >= 400)

    if name == "pmg_card_submit":
        st, obj = http(T3_BASE, "/pmg/kinetic/v1/actions/%s/card" % args["actionId"],
                       {"operator": op(args.get("operatorId"), args.get("tokenJti")),
                        "cardId": args.get("cardId"), "fields": args.get("fields") or {}},
                       hint=HINT_T3)
        return text_result(obj, is_error=st >= 400,
                           note="已执行，回执见下。" if obj.get("status") == "applied" else None)

    if name == "pmg_card_cancel":
        st, obj = http(T3_BASE, "/pmg/kinetic/v1/actions/%s/card/cancel" % args["actionId"],
                       {"operator": op(args.get("operatorId"), args.get("tokenJti")),
                        "cardId": args.get("cardId"), "reason": args.get("reason")},
                       hint=HINT_T3)
        return text_result(obj, is_error=st >= 400)

    raise RpcError(-32601, "unknown tool: %s" % name)


def handle(msg):
    mid = msg.get("id")
    method = msg.get("method")
    params = msg.get("params") or {}

    try:
        if method == "initialize":
            want = params.get("protocolVersion") or PROTOCOL
            return {"jsonrpc": "2.0", "id": mid, "result": {
                "protocolVersion": want if want in (PROTOCOL, "2025-03-26") else PROTOCOL,
                "capabilities": {"tools": {"listChanged": False}, "resources": {"listChanged": False}},
                "serverInfo": SERVER_INFO,
                "instructions": "先读 resources/list 取发现模板：resources/read 读 pmg://queries/actions "
                                "取动作清单模板（读 action-fields 取字段模板），把模板原文作为 "
                                "pmg_context 的单条 sparql 入参执行，得到动作与字段清单；"
                                "实例数据用 pmg_instances 查；再 pmg_act 发起；返回 need_input 时把卡片交给用户，"
                                "补入后用 pmg_card_submit 提交，放弃用 pmg_card_cancel。",
            }}
        if method in ("notifications/initialized", "initialized"):
            return None
        if method == "ping":
            return {"jsonrpc": "2.0", "id": mid, "result": {}}
        if method == "tools/list":
            return {"jsonrpc": "2.0", "id": mid, "result": {"tools": TOOLS}}
        if method == "resources/list":
            items = [{k: r[k] for k in ("uri", "name", "description", "mimeType")}
                     for r in RESOURCES]
            return {"jsonrpc": "2.0", "id": mid, "result": {"resources": items}}
        if method == "resources/read":
            uri = params.get("uri")
            text = read_resource(uri) if uri else None
            if text is None:
                raise RpcError(-32602, "unknown resource uri: %s" % uri)
            return {"jsonrpc": "2.0", "id": mid,
                    "result": {"contents": [{"uri": uri, "mimeType": "application/sparql-query",
                                             "text": text}]}}
        if method == "tools/call":
            name = params.get("name")
            args = params.get("arguments") or {}
            if name not in TOOL_NAMES:
                raise RpcError(-32601, "unknown tool: %s" % name)
            missing = [k for k in REQUIRED[name] if args.get(k) is None]
            if missing:
                raise RpcError(-32602, "missing argument(s) for %s: %s"
                               % (name, ", ".join(missing)))
            try:
                result = call_tool(name, args)
            except RpcError:
                raise
            except Exception as e:
                log_err("tool %s failed: %s" % (name, e))
                result = text_result({"error": str(e)[:300]}, is_error=True)
            return {"jsonrpc": "2.0", "id": mid, "result": result}
    except RpcError as e:
        return {"jsonrpc": "2.0", "id": mid,
                "error": {"code": e.code, "message": e.message}}

    if mid is None:
        return None
    return {"jsonrpc": "2.0", "id": mid,
            "error": {"code": -32601, "message": "method not found: %s" % method}}


def main():
    log_err("started, t1=%s t2=%s t3=%s, tools=%d" % (T1_BASE, T2_BASE, T3_BASE, len(TOOLS)))
    for raw in sys.stdin.buffer:
        line = raw.decode("utf-8", "ignore").strip()
        if not line:
            continue
        try:
            msg = json.loads(line)
        except ValueError:
            emit({"jsonrpc": "2.0", "id": None,
                  "error": {"code": -32700, "message": "parse error"}})
            continue
        if isinstance(msg, list):
            outs = [r for r in (handle(m) for m in msg) if r]
            if outs:
                emit(outs)
            continue
        out = handle(msg)
        if out:
            emit(out)


if __name__ == "__main__":
    main()
