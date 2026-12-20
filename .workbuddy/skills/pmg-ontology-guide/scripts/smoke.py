# -*- coding: utf-8 -*-
"""只读冒烟：按 skill 规定的顺序走一遍真实 MCP stdio 链路（Java 版 MCP）。

用法（仓库根目录）：
    python .workbuddy/skills/pmg-ontology-guide/scripts/smoke.py

前置：T1 :7301、T2 :7302、T3 :7303 已启动，onto/app/onto-mcp.jar 存在。
身份默认 fzr01 / jti-fzr01-test，可用环境变量 ONTO_OPERATOR / ONTO_TOKEN_JTI 覆盖；
Java 可用 ONTO_JAVA_EXE 或 JAVA_HOME 指定，默认 C:\\Program Files\\Java\\jdk-17\\bin\\java.exe。
本脚本不调用 onto_actions，不写业务数据（onto_instances 会产生一条审计记录）。
"""

import json
import os
import subprocess
from pathlib import Path

def find_root():
    """定位部署根目录：ONTO_ROOT > 项目级 .workbuddy 布局 > 默认安装路径。"""
    env_root = os.environ.get("ONTO_ROOT")
    if env_root:
        return Path(env_root)
    try:
        cand = Path(__file__).resolve().parents[4]
        if (cand / "onto" / "app" / "onto-mcp.jar").exists() or (cand / "onto" / "conf" / "queries").exists():
            return cand
    except IndexError:
        pass
    fallback = Path(r"D:\My_play\业务本体mcp研究")
    if (fallback / "onto" / "app" / "onto-mcp.jar").exists():
        return fallback
    return Path(__file__).resolve().parents[4]


ROOT = find_root()
JAR = ROOT / "onto" / "app" / "onto-mcp.jar"
QUERIES = ROOT / "onto" / "conf" / "queries"
OPERATOR = os.environ.get("ONTO_OPERATOR", "fzr01")
TOKEN = os.environ.get("ONTO_TOKEN_JTI", "jti-fzr01-test")

PREFIX = "PREFIX pm: <http://example.org/pmg#>\nPREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>\n"


def java_exe():
    if os.environ.get("ONTO_JAVA_EXE"):
        return os.environ["ONTO_JAVA_EXE"]
    if os.environ.get("JAVA_HOME"):
        cand = Path(os.environ["JAVA_HOME"]) / "bin" / "java.exe"
        if cand.exists():
            return str(cand)
    default = r"C:\Program Files\Java\jdk-17\bin\java.exe"
    return default if Path(default).exists() else "java"


class Client(object):
    def __init__(self):
        env = dict(os.environ)
        env.setdefault("T1_BASE", "http://127.0.0.1:7301")
        env.setdefault("T2_BASE", "http://127.0.0.1:7302")
        env.setdefault("T3_BASE", "http://127.0.0.1:7303")
        env["MCP_QUERIES_DIR"] = str(QUERIES)
        self.p = subprocess.Popen(
            [java_exe(), "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
             "-Dstderr.encoding=UTF-8", "-Duser.timezone=Asia/Shanghai",
             "-jar", str(JAR)],
            cwd=str(ROOT), stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL, env=env)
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
        # 工具结果可能先附一行中文摘要（note），再接 JSON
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
    if not JAR.exists():
        print("FAIL 缺少 %s（先构建并拷入 onto/app/onto-mcp.jar）" % JAR)
        return 1
    c = Client()
    ok = True
    try:
        r = c.rpc("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                 "clientInfo": {"name": "pmg-skill-smoke", "version": "1"}})
        ok &= check("S1 initialize 返回 serverInfo",
                    r.get("result", {}).get("serverInfo", {}).get("name") == "onto-tools")

        tools = c.rpc("tools/list", {})["result"]["tools"]
        names = [t["name"] for t in tools]
        expect = {"onto_context", "onto_instances", "onto_actions", "onto_card_view",
                  "onto_card_submit", "onto_card_cancel"}
        ok &= check("S2 发现 6 个工具", len(names) == 6 and set(names) == expect, names)

        res_list = c.rpc("resources/list", {})["result"]["resources"]
        uris = [x["uri"] for x in res_list]
        ok &= check("S3 发现 2 个资源", len(uris) == 2
                    and "onto://queries/actions" in uris and "onto://queries/action-fields" in uris, uris)

        actions_tpl = c.rpc("resources/read", {"uri": "onto://queries/actions"})["result"]["contents"][0]["text"]
        ok &= check("S4 resources/read 返回动作清单模板", "pm:Action" in actions_tpl)

        res, body = c.call("onto_context", {"sparql": actions_tpl})
        ok &= check("S5 onto_context 执行动作清单模板", not res.get("isError") and body.get("rowCount", 0) > 0,
                    body)

        q1 = PREFIX + "SELECT ?a ?label WHERE { ?a a pm:Action ; rdfs:label ?label } ORDER BY ?a"
        res, body = c.call("onto_context", {"sparql": q1})
        ok &= check("S6 onto_context 查定义库（bindings）",
                    not res.get("isError") and body.get("rowCount", 0) > 0 and "bindings" in body, body)

        q4 = ("PREFIX pm: <http://example.org/pmg#> "
              "SELECT ?id ?code WHERE { ?p a pm:Project ; pm:serialId ?id . "
              "OPTIONAL { ?p pm:projectCode ?code } } ORDER BY ?id LIMIT 3")
        res, body = c.call("onto_instances", {"sparql": q4, "operatorId": OPERATOR, "tokenJti": TOKEN})
        ok &= check("S7 onto_instances 查实例（rows + regNo）",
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
    import sys
    sys.exit(main())
