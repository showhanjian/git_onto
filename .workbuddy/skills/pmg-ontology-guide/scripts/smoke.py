# -*- coding: utf-8 -*-
"""只读冒烟：按 skill 规定的顺序走一遍真实 MCP stdio 链路。

用法（仓库根目录）：
    python .workbuddy/skills/pmg-ontology-guide/scripts/smoke.py

前置：T1 :7301、T2 :7302、T3 :7303 已启动。
身份默认 fzr01 / jti-fzr01-test，可用环境变量 PMG_OPERATOR / PMG_TOKEN_JTI 覆盖。
本脚本不调用 pmg_act，不写业务数据。
"""

import json
import os
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
OPERATOR = os.environ.get("PMG_OPERATOR", "fzr01")
TOKEN = os.environ.get("PMG_TOKEN_JTI", "jti-fzr01-test")

PREFIX = "PREFIX pm: <http://example.org/pmg#>\nPREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>\n"


class Client(object):
    def __init__(self):
        self.p = subprocess.Popen(
            [sys.executable, str(ROOT / "graphdb" / "mcp_server.py")],
            cwd=str(ROOT), stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL)
        self.i = 0

    def rpc(self, method, params=None):
        self.i += 1
        msg = {"jsonrpc": "2.0", "id": self.i, "method": method}
        if params is not None:
            msg["params"] = params
        self.p.stdin.write((json.dumps(msg, ensure_ascii=False) + "\n").encode("utf-8"))
        self.p.stdin.flush()
        line = self.p.stdout.readline()
        if not line:
            raise RuntimeError("MCP server closed stdout")
        return json.loads(line.decode("utf-8"))

    def call(self, name, args):
        r = self.rpc("tools/call", {"name": name, "arguments": args})
        res = r["result"]
        text = res["content"][0]["text"]
        # 工具成功时可能先附一行中文摘要（note），再接 JSON
        payload = json.loads(text[text.find("{"):])
        return res, payload

    def close(self):
        try:
            self.p.stdin.close()
        finally:
            self.p.terminate()


def check(label, cond, detail=""):
    print(("PASS " if cond else "FAIL ") + label + ((" -> " + str(detail)) if detail and not cond else ""))
    return cond


def main():
    c = Client()
    ok = True
    try:
        r = c.rpc("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                 "clientInfo": {"name": "pmg-skill-smoke", "version": "1"}})
        ok &= check("S1 initialize 返回 serverInfo", r.get("result", {}).get("serverInfo", {}).get("name") == "pmg-ontology-tools")

        tools = c.rpc("tools/list", {})["result"]["tools"]
        names = [t["name"] for t in tools]
        ok &= check("S2 发现 8 个工具", len(names) == 8 and "pmg_actions" in names, names)

        res, body = c.call("pmg_actions", {})
        ok &= check("S3 pmg_actions 返回动作目录", not res.get("isError") and len(body.get("actions", [])) > 0,
                    body)

        q1 = PREFIX + "SELECT ?a ?label WHERE { ?a a pm:Action ; rdfs:label ?label } ORDER BY ?a"
        res, body = c.call("pmg_context", {"sparql": q1})
        ok &= check("S4 pmg_context 查定义库（bindings）", not res.get("isError") and body.get("rowCount", 0) > 0,
                    body)

        q4 = ("PREFIX pm: <http://example.org/pmg#> "
              "SELECT ?id ?code WHERE { ?p a pm:Project ; pm:serialId ?id . "
              "OPTIONAL { ?p pm:projectCode ?code } } ORDER BY ?id LIMIT 3")
        res, body = c.call("pmg_instances", {"sparql": q4, "operatorId": OPERATOR, "tokenJti": TOKEN})
        ok &= check("S5 pmg_instances 查实例（rows + regNo）",
                    not res.get("isError") and body.get("rowCount", 0) > 0 and bool(body.get("regNo")),
                    body)
    except Exception as e:
        ok = False
        print("FAIL 执行异常: %s" % e)
    finally:
        c.close()
    print("RESULT:", "PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
