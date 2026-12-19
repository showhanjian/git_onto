# -*- coding: utf-8 -*-
"""统一 MCP 工具层验证：6 个工具（HITL 读合并+写分离）+ 2 个发现资源 + 协议错误分类 + stdout 纯净

前置：T1 :7301、T2 :7302、T3 受控行动 :7303、外部四服务 7311-7314、pmg-mysql、GraphDB 7200
    python graphdb/t1/t1_service.py
    python graphdb/t2/t2_service.py
    python graphdb/t3/api.py

用法：
    python graphdb/test_mcp_unified.py
"""

import datetime
import json
import os
import queue
import re
import subprocess
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
MCP = os.path.join(HERE, "mcp_server.py")
PY = sys.executable
PREFIX = "PREFIX pm: <http://example.org/pmg#>\n"
PASS, FAIL = [], []
RAW = []


def check(name, cond, detail=""):
    (PASS if cond else FAIL).append(name)
    print(("  PASS  " if cond else "  FAIL  ") + name + (("   <- " + str(detail)) if detail and not cond else ""))


def fresh_project():
    """已签约且未首付的项目内部序号（用于 A-05 出卡；卡内回填后走外部，不污染其他阶段）"""
    p = subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
                        "-D", "pmg", "-N", "-B"], input=(
        "SELECT p.id FROM t_project p WHERE p.sign_state='state-sign-signed' "
        "AND NOT EXISTS (SELECT 1 FROM t_ext_fact f WHERE f.domain='first' "
        "AND f.project_id=p.id) ORDER BY p.id LIMIT 1;"),
        capture_output=True, text=True, encoding="utf-8")
    out = (p.stdout or "").strip()
    return out.split("\n")[0].strip() if out else None


class Mcp(object):
    def __init__(self):
        self.p = subprocess.Popen([PY, MCP], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, cwd=HERE)
        self.q = queue.Queue()
        threading.Thread(target=self._reader, daemon=True).start()
        self.n = 0

    def _reader(self):
        for line in self.p.stdout:
            txt = line.decode("utf-8", "ignore").strip()
            if not txt:
                continue
            RAW.append(txt)
            try:
                self.q.put(json.loads(txt))
            except ValueError:
                self.q.put({"__bad__": txt})

    def request(self, method, params=None, timeout=40):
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

    def call(self, name, arguments):
        r = self.request("tools/call", {"name": name, "arguments": arguments})
        res = r.get("result") or {}
        txt = ((res.get("content") or [{}])[0]).get("text", "") if res else ""
        body = {}
        m = re.search(r"\{.*\}", txt, re.S)
        if m:
            try:
                body = json.loads(m.group(0))
            except ValueError:
                body = {}
        return r, res, txt, body

    def close(self):
        try:
            self.p.stdin.close()
        except Exception:
            pass
        try:
            self.p.terminate()
            self.p.wait(timeout=5)
        except Exception:
            self.p.kill()


def main():
    m = Mcp()
    try:
        r = m.request("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                     "clientInfo": {"name": "unified-test", "version": "0"}})
        info = (r.get("result") or {}).get("serverInfo") or {}
        check("U1.1 initialize 返回统一工具层身份",
              info.get("name") == "pmg-ontology-tools", r)

        r = m.request("tools/list")
        tools = [t["name"] for t in ((r.get("result") or {}).get("tools") or [])]
        want = ["pmg_context", "pmg_instances", "pmg_act",
                "pmg_cards", "pmg_card_submit", "pmg_card_cancel"]
        check("U1.2 tools/list 恰好 6 个且名称一致（读合并+写分离）", tools == want, tools)

        # ---- 发现类：改走 resources 模板 + pmg_context ----
        r = m.request("resources/list")
        uris = {x["uri"] for x in ((r.get("result") or {}).get("resources") or [])}
        check("U1.3 resources/list 两个发现模板齐备",
              uris == {"pmg://queries/actions", "pmg://queries/action-fields"}, uris)
        r = m.request("resources/read", {"uri": "pmg://queries/actions"})
        tmpl = ((r.get("result") or {}).get("contents") or [{}])[0].get("text", "")
        check("U2 发现模板可取回且为 SELECT", "SELECT" in tmpl and "?actionId" in tmpl, tmpl[:120])

        r, res, txt, body = m.call("pmg_context", {"sparql": PREFIX + "SELECT ?a WHERE { ?a a pm:Action }"})
        check("U3 pmg_context 查定义库返回动作清单",
              not res.get("isError") and body.get("rowCount") == 14, (res.get("isError"), body.get("rowCount")))

        r, res, txt, body = m.call("pmg_context", {"sparql": "INSERT DATA { <urn:x> <urn:p> 1 }"})
        check("U4 pmg_context 写语句被拒且保留 code",
              res.get("isError") is True and body.get("code") == "query_not_select",
              (res.get("isError"), body.get("code")))

        r, res, txt, body = m.call("pmg_instances", {
            "sparql": PREFIX + "SELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }",
            "operatorId": "fzr01", "tokenJti": "jti-fzr01-test"})
        rows = body.get("rows") or [{}]
        q = subprocess.run(["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
                            "-D", "pmg", "-N", "-B"], input="SELECT COUNT(*) FROM t_project;",
                           capture_output=True, text=True, encoding="utf-8")
        expect_n = (q.stdout or "").strip().split("\n")[0].strip()
        check("U5 pmg_instances 授权角色（role-A）返回行与登记号",
              not res.get("isError") and body.get("regNo") and rows[0].get("c") == expect_n,
              (res.get("isError"), body.get("regNo"), rows, expect_n))

        r, res, txt, body = m.call("pmg_instances", {
            "sparql": PREFIX + "SELECT (COUNT(*) AS ?c) WHERE { ?s a pm:Project }",
            "operatorId": "u-system01", "tokenJti": "jti-system01-test"})
        check("U6 pmg_instances 无权角色（role-system）403 且登记号仍在",
              res.get("isError") is True and body.get("code") == "no_permission" and body.get("regNo"),
              (res.get("isError"), body.get("code"), body.get("regNo")))

        # ---- 执行类：出卡 → 视图 → 回填 ----
        proj = fresh_project()
        if not proj:
            check("U7 pmg_act 出卡（A-05）", False, "无可用的已签约未首付项目，请先重置演示数据")
        else:
            r, res, txt, body = m.call("pmg_act", {
                "actionId": "A-05", "operatorId": "hostmcp", "tokenJti": "jti-hostmcp-test",
                "params": {"projectId": proj, "stage": "first"}})
            cid = body.get("cardId")
            check("U7 pmg_act 出卡（A-05）", body.get("status") == "need_input" and cid,
                  (proj, body.get("status"), body.get("code")))

            if cid:
                r, res, txt, body2 = m.call("pmg_cards", {"op": "view", "cardId": cid})
                check("U8 pmg_cards[view] 返回 open 卡与缺失项",
                      not res.get("isError") and body2.get("state") == "open" and cid == body2.get("cardId"),
                      (res.get("isError"), body2.get("state")))

                r0 = m.request("tools/call", {"name": "pmg_cards", "arguments": {"op": "view"}})
                check("U8b pmg_cards 条件必填缺 cardId → -32602",
                      ((r0.get("error") or {}).get("code")) == -32602, r0)

                r, res, txt, body2 = m.call("pmg_card_submit", {
                    "actionId": "A-05", "cardId": cid, "operatorId": "hostmcp",
                    "tokenJti": "jti-hostmcp-test",
                    "fields": {"amount": 1000,
                               "date": datetime.date.today().isoformat(),
                               "voucherId": "V-MCP"}})
                check("U9 pmg_card_submit 回填后执行并给回执",
                      not res.get("isError") and body2.get("status") == "applied"
                      and (body2.get("receipt") or body2.get("result") or body2.get("traceId")),
                      (res.get("isError"), body2.get("status"), body2.get("code")))

                r, res, txt, body3 = m.call("pmg_cards", {"op": "list", "operatorId": "hostmcp"})
                cards = body3.get("cards") if isinstance(body3.get("cards"), list) else \
                    (body3 if isinstance(body3, list) else [])
                ids = [c.get("cardId") for c in cards if isinstance(c, dict)]
                check("U10 pmg_cards[list] 不含已消费卡", not res.get("isError") and cid not in ids,
                      (res.get("isError"), ids[:5]))

                r0 = m.request("tools/call", {"name": "pmg_cards", "arguments": {"op": "list"}})
                check("U10b pmg_cards 条件必填缺 operatorId → -32602",
                      ((r0.get("error") or {}).get("code")) == -32602, r0)

            # 再造一张卡用于取消
            proj2 = fresh_project()
            if proj2:
                r, res, txt, body4 = m.call("pmg_act", {
                    "actionId": "A-05", "operatorId": "hostmcp", "tokenJti": "jti-hostmcp-test",
                    "params": {"projectId": proj2, "stage": "first"}})
                cid2 = body4.get("cardId")
                r, res, txt, body5 = m.call("pmg_card_cancel", {
                    "actionId": "A-05", "cardId": cid2, "operatorId": "hostmcp",
                    "tokenJti": "jti-hostmcp-test", "reason": "MCP 统一层测试"}) if cid2 else (r, res, txt, {})
                check("U11 pmg_card_cancel 生效", body5.get("state") == "cancelled"
                      or body5.get("status") == "cancelled", body5.get("code") or body5.get("state"))

        # ---- 协议错误分类 ----
        r = m.request("tools/call", {"name": "pmg_no_such_tool", "arguments": {}})
        check("U12 未知工具 → -32601",
              ((r.get("error") or {}).get("code")) == -32601, r)

        r = m.request("tools/call", {"name": "pmg_instances", "arguments": {"sparql": "SELECT ?s WHERE{?s ?p ?o}"}})
        check("U13 缺参数 → -32602（点名缺 operatorId/tokenJti）",
              ((r.get("error") or {}).get("code")) == -32602
              and "operatorId" in ((r.get("error") or {}).get("message") or ""), r)

        bad = [x for x in RAW if not x.startswith("{")]
        check("U14 stdout 只含 JSON-RPC 帧（%d 行全部可解析）" % len(RAW),
              not bad and all(_is_json(x) for x in RAW), bad[:3])
    finally:
        m.close()

    print("\n=== %d PASS / %d FAIL ===" % (len(PASS), len(FAIL)))
    if FAIL:
        print("FAIL: " + "; ".join(FAIL))
    return 0 if not FAIL else 1


def _is_json(s):
    try:
        json.loads(s)
        return True
    except ValueError:
        return False


if __name__ == "__main__":
    sys.exit(main())
