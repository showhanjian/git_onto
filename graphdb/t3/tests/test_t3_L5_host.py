# -*- coding: utf-8 -*-
"""T3 测试 L5：宿主协同（目录 / 开放卡 / 单卡视图 / 取消 / MCP 工具层）

前置：pmg-mysql、GraphDB 7200、受控行动 7303 在跑（外部四服务非必需，本层不触达外部）
    python graphdb/t3/api.py

用法：
    python graphdb/t3/tests/test_t3_L5_host.py
"""

import json
import os
import queue
import re
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("T3_BASE", "http://127.0.0.1:7303")
HERE = os.path.dirname(os.path.abspath(__file__))  # graphdb/t3/tests
T3_DIR = os.path.dirname(HERE)                     # graphdb/t3
ROOT = os.path.dirname(T3_DIR)                     # graphdb/
MCP = os.path.join(ROOT, "mcp_server.py")          # 统一工具层（7 工具 + 2 发现资源）
PY = sys.executable
PASS, FAIL = [], []


def call(path, body=None, method=None, timeout=25):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data, method=method or ("POST" if data else "GET"),
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode("utf-8", "ignore")[:200]}


def check(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(("  PASS  " if cond else "  FAIL  ") + name + (("   <- " + str(detail)) if detail and not cond else ""))


def op(uid, roles):
    """身份只由令牌解析：角色取自 t_user_token，不再由请求体自报。"""
    return {"id": uid, "tokenJti": "jti-%s-test" % uid}


def fresh_project():
    """已签约且未首付的项目，用于出 A-05 填充卡（不发外部调用）"""
    p = subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
                        "-D", "pmg", "-N", "-B"], input=(
        "SELECT p.id FROM t_project p WHERE p.sign_state='state-sign-signed' "
        "AND NOT EXISTS (SELECT 1 FROM t_ext_fact f WHERE f.domain='first' "
        "AND f.project_id=p.id) ORDER BY p.id LIMIT 1;"),
        capture_output=True, text=True, encoding="utf-8")
    out = (p.stdout or "").strip()
    return out.split("\n")[0].strip() if out else None


def issue_card(aid, operator, params):
    st, r = call("/pmg/kinetic/v1/actions/" + aid, {"operator": operator, "params": params})
    return st, r


class Mcp(object):
    """stdio MCP 客户端：逐行 JSON-RPC，后台线程收响应"""

    def __init__(self):
        # 统一工具层已升位到 graphdb/mcp_server.py（8 工具），此处只做宿主侧调用验证
        self.p = subprocess.Popen([PY, MCP],
                                  stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, cwd=ROOT)
        self.q = queue.Queue()
        self.t = threading.Thread(target=self._reader, daemon=True)
        self.t.start()
        self.n = 0

    def _reader(self):
        for line in self.p.stdout:
            try:
                self.q.put(json.loads(line.decode("utf-8", "ignore")))
            except ValueError:
                continue

    def request(self, method, params=None, timeout=25):
        self.n += 1
        mid = self.n
        msg = {"jsonrpc": "2.0", "id": mid, "method": method}
        if params is not None:
            msg["params"] = params
        self.p.stdin.write((json.dumps(msg, ensure_ascii=False) + "\n").encode("utf-8"))
        self.p.stdin.flush()
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                r = self.q.get(timeout=max(0.1, deadline - time.time()))
            except queue.Empty:
                break
            if r.get("id") == mid:
                return r
        return {"error": {"code": -1, "message": "timeout"}}

    def notify(self, method):
        self.p.stdin.write((json.dumps({"jsonrpc": "2.0", "method": method}) + "\n").encode("utf-8"))
        self.p.stdin.flush()

    def close(self):
        try:
            self.p.stdin.close()
        except Exception:
            pass
        try:
            self.p.terminate()
            self.p.wait(timeout=5)
        except Exception:
            pass


def main():
    print("[准备] 健康检查")
    try:
        st, h = call("/health")
    except Exception as e:
        print("  受控行动未启动：%s\n  请先 python graphdb/t3/api.py" % e)
        return 1
    if st != 200:
        print("  /health 异常", st, h)
        return 1
    print("  actions=%s logRows=%s openCards=%s" % (h["actions"], h["logRows"], h.get("openCards")))

    # ---------- H1 能力目录 ----------
    print("\n[H1] 能力目录 GET /actions（宿主发现入口）")
    st, cat = call("/pmg/kinetic/v1/actions")
    acts = cat.get("actions") or []
    check("H1.1 返回 13 个动力层动作", st == 200 and len(acts) == 13, (st, len(acts)))
    a5 = next((a for a in acts if a["actionId"] == "A-05"), None)
    check("H1.2 A-05 中文名为「首付登记」", a5 and a5.get("title") == "首付登记", a5 and a5.get("title"))
    check("H1.3 目录带执行角色与参数族",
          a5 and a5.get("permission") == ["role-C"] and a5.get("params") == "register",
          a5 and (a5.get("permission"), a5.get("params")))
    f0 = (a5 or {}).get("fields", [{}])[0]
    check("H1.4 字段规格可直接渲染（name/label/type/enum/value）",
          all(k in f0 for k in ("name", "label", "type", "enum", "value")), f0)

    # ---------- H2 出卡 → 开放卡列表 ----------
    print("\n[H2] 出卡 → GET /cards 开放卡列表")
    P = fresh_project()
    if not P:
        print("  无「已签约未首付」项目，跳过 H2-H5")
        P = None
    else:
        uid = "host01"
        st, card = issue_card("A-05", op(uid, ["role-C"]),
                              {"projectId": P, "stage": "first"})
        cid = card.get("cardId")
        check("H2.1 出卡成功", st == 200 and bool(cid), (st, card.get("status")))
        check("H2.2 卡片带 title 与 actions 渲染契约",
              card.get("title") == "首付登记" and [a["id"] for a in card.get("actions", [])] == ["submit", "cancel"],
              (card.get("title"), card.get("actions")))
        check("H2.3 卡片带 state 与 ttlRemaining",
              card.get("state") == "open" and (card.get("ttlRemaining") or 0) > 0,
              (card.get("state"), card.get("ttlRemaining")))

        st, lst = call("/pmg/kinetic/v1/cards?operator=%s&state=open" % uid)
        ids = [c["cardId"] for c in (lst.get("cards") or [])]
        check("H2.4 我的开放卡列表含该卡", st == 200 and cid in ids, (st, ids[:5]))
        st, lst2 = call("/pmg/kinetic/v1/cards?operator=%s&state=open" % "someone-else")
        check("H2.5 他人查不到我的卡", cid not in [c["cardId"] for c in (lst2.get("cards") or [])])

        st, v = call("/pmg/kinetic/v1/cards/" + cid)
        check("H2.6 单卡视图可重渲染",
              st == 200 and v.get("state") == "open" and v.get("status") == "need_input"
              and len(v.get("missing") or []) == 3, (st, v.get("state"), v.get("missing")))

        # ---------- H3 取消 ----------
        print("\n[H3] 取消卡片（用户关闭）")
        st, c1 = call("/pmg/kinetic/v1/actions/A-05/card/cancel",
                      {"operator": op(uid, ["role-C"]), "cardId": cid, "reason": "L5 测试"})
        check("H3.1 取消成功", st == 200 and c1.get("state") == "cancelled", (st, c1))
        st, v2 = call("/pmg/kinetic/v1/cards/" + cid)
        check("H3.2 取消后状态由事件推导为 cancelled",
              v2.get("state") == "cancelled" and v2.get("status") == "closed", (v2.get("state"), v2.get("status")))
        st, c2 = call("/pmg/kinetic/v1/actions/A-05/card/cancel",
                      {"operator": op(uid, ["role-C"]), "cardId": cid})
        check("H3.3 重复取消幂等（200 + replayed）", st == 200 and c2.get("replayed") is True, (st, c2))
        st, sub = call("/pmg/kinetic/v1/actions/A-05/card",
                       {"operator": op(uid, ["role-C"]), "cardId": cid,
                        "fields": {"amount": 1000, "date": "2026-12-14", "voucherId": "V-L5"}})
        check("H3.4 取消后不能再提交（409 card_cancelled）",
              st == 409 and sub.get("code") == "card_cancelled", (st, sub))
        st, lg = call("/log/" + cid)
        evs = [e["event"] for e in (lg.get("events") or [])]
        check("H3.5 日志含 issue → cancelled 且无 consumed",
              evs[:1] == ["card_issue"] and "card_cancelled" in evs and "card_consumed" not in evs, evs)
        st, lst3 = call("/pmg/kinetic/v1/cards?operator=%s&state=cancelled" % uid)
        check("H3.6 state=cancelled 可查到", cid in [c["cardId"] for c in (lst3.get("cards") or [])])
        st, lst4 = call("/pmg/kinetic/v1/cards?operator=%s&state=open" % uid)
        check("H3.7 已取消卡不再出现在 open 列表", cid not in [c["cardId"] for c in (lst4.get("cards") or [])])

        # ---------- H4 归属 ----------
        print("\n[H4] 取消的归属校验")
        st, card2 = issue_card("A-05", op("host02", ["role-C"]),
                               {"projectId": P, "stage": "first"})
        cid2 = card2.get("cardId")
        st, r = call("/pmg/kinetic/v1/actions/A-05/card/cancel",
                     {"operator": op("host03", ["role-C"]), "cardId": cid2})
        check("H4.1 他人取消 → 409 card_mismatch", st == 409 and r.get("code") == "card_mismatch", (st, r))
        st, r = call("/pmg/kinetic/v1/actions/A-01/card/cancel",
                     {"operator": op("host02", ["role-C"]), "cardId": cid2})
        check("H4.2 动作不符 → 409 card_mismatch", st == 409 and r.get("code") == "card_mismatch", (st, r))
        call("/pmg/kinetic/v1/actions/A-05/card/cancel",
             {"operator": op("host02", ["role-C"]), "cardId": cid2})

    # ---------- H5 MCP 工具层 ----------
    print("\n[H5] MCP 工具层（stdio JSON-RPC）")
    m = Mcp()
    try:
        r = m.request("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                     "clientInfo": {"name": "l5-test", "version": "0"}})
        info = (r.get("result") or {}).get("serverInfo") or {}
        check("H5.1 initialize 返回协议与 serverInfo",
              info.get("name") == "pmg-ontology-tools", r)
        m.notify("notifications/initialized")
        r = m.request("tools/list")
        tools = {t["name"] for t in ((r.get("result") or {}).get("tools") or [])}
        check("H5.2 六个工具齐备（读合并+写分离）", tools == {"pmg_context", "pmg_instances",
                                             "pmg_act", "pmg_cards",
                                             "pmg_card_submit", "pmg_card_cancel"}, tools)

        r = m.request("resources/list")
        res_uris = {x["uri"] for x in ((r.get("result") or {}).get("resources") or [])}
        check("H5.2b 两个发现模板资源齐备",
              res_uris == {"pmg://queries/actions", "pmg://queries/action-fields"}, res_uris)

        r = m.request("resources/read", {"uri": "pmg://queries/actions"})
        tmpl = ((r.get("result") or {}).get("contents") or [{}])[0].get("text", "")
        check("H5.3 发现模板可取回且为 SELECT 查询",
              "SELECT" in tmpl and "?actionId" in tmpl, tmpl[:120])

        r = m.request("tools/call", {"name": "pmg_act", "arguments": {
            "actionId": "A-05", "operatorId": "hostmcp", "tokenJti": "jti-hostmcp-test",
            "params": {"projectId": P or "6", "stage": "first"}}})  # 6 = 220385-25065 的内部序号
        res = r.get("result") or {}
        txt = ((res.get("content") or [{}])[0]).get("text", "")
        body = {}
        m2 = re.search(r"\{.*\}", txt, re.S)
        if m2:
            try:
                body = json.loads(m2.group(0))
            except ValueError:
                body = {}
        check("H5.4 pmg_act 出卡并返回 need_input 卡片",
              body.get("status") == "need_input" and body.get("cardId"), txt[:160])
        mcp_cid = body.get("cardId")

        if mcp_cid:
            r = m.request("tools/call", {"name": "pmg_card_cancel", "arguments": {
                "actionId": "A-05", "cardId": mcp_cid, "operatorId": "hostmcp",
                "tokenJti": "jti-hostmcp-test", "reason": "MCP 测试"}})
            txt = (((r.get("result") or {}).get("content") or [{}])[0]).get("text", "")
            check("H5.5 pmg_card_cancel 生效", "cancelled" in txt, txt[:160])
            r = m.request("tools/call", {"name": "pmg_cards",
                                         "arguments": {"op": "view", "cardId": mcp_cid}})
            txt = (((r.get("result") or {}).get("content") or [{}])[0]).get("text", "")
            check("H5.6 pmg_cards[view] 看到 cancelled", '"state": "cancelled"' in txt, txt[:160])
            r = m.request("tools/call", {"name": "pmg_cards", "arguments": {"op": "bad"}})
            check("H5.6b pmg_cards 非法 op → -32602",
                  ((r.get("error") or {}).get("code")) == -32602, r)

        r = m.request("tools/call", {"name": "no_such_tool", "arguments": {}})
        check("H5.7 未知工具 → 协议错误 -32601",
              ((r.get("error") or {}).get("code")) == -32601, r)

        r = m.request("tools/call", {"name": "pmg_act", "arguments": {
            "actionId": "A-02", "operatorId": "hostmcp2", "tokenJti": "jti-hostmcp2-test",
            "params": {"requestId": "q", "projectId": "6", "stage": "sign",
                       "changes": "amount=1"}}})
        res = r.get("result") or {}
        check("H5.8 越权调用经 MCP 返回 isError（判定仍在受控行动）",
              res.get("isError") is True and "prohibition" in json.dumps(res, ensure_ascii=False),
              json.dumps(res, ensure_ascii=False)[:200])
    finally:
        m.close()

    print("\n结果: %d PASS / %d FAIL" % (len(PASS), len(FAIL)))
    if FAIL:
        print("失败项:", FAIL)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
