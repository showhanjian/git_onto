# -*- coding: utf-8 -*-
"""T4 全链路演示：经统一 MCP 工具层把「签约 → 首付 → 验收 → 尾款」四阶段走一遍

这不是测试，只做演示：每步打印工具名、入参摘要、结果（回执号 / 外部权威状态 /
本体状态）或拒绝原因；不做断言，退出码只反映「链路是否走完」。

前置（都在跑）：
    docker start pmg-mysql
    python graphdb/t1/t1_service.py              # 7301 定义库
    python graphdb/t2/t2_service.py              # 7302 实例库
    python graphdb/t3/ext_services.py --serve    # 7311-7314 外部四服务
    python graphdb/t3/api.py                     # 7320 门面
    # GraphDB 7200 需在跑（本体判据与形状）

用法：
    python graphdb/demo/demo_all.py                # 自动挑项目
    python graphdb/demo/demo_all.py 220385-25065   # 指定项目

每次运行会真实推进一个项目的四个阶段（写外部四服务与事实库），属预期行为。
挑不到可用项目时脚本会给出重置命令，不会静默失败。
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
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)                       # graphdb/
MCP = os.path.join(ROOT, "mcp_server.py")
PY = sys.executable
DB = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
      "-D", "pmg", "-N", "-B"]
BASE_T3 = os.environ.get("T3_BASE", "http://127.0.0.1:7320")

# 角色：签约与验收由负责人（role-A）做，首付与尾款由财务（role-C）做
A_USER, C_USER = "fzr01", "caiwu01"
TODAY = datetime.date.today().isoformat()
TAG = "DEMO-%s" % datetime.datetime.now().strftime("%m%d%H%M%S")
MILESTONES = []


def sql(stmt, rows=False):
    p = subprocess.run(DB, input=stmt + "\n", capture_output=True, text=True, encoding="utf-8")
    if p.returncode != 0:
        raise RuntimeError((p.stderr or "").strip()[:300])
    out = (p.stdout or "").strip()
    if not rows:
        return out
    return [l.split("\t") for l in out.split("\n") if l]


def head(txt):
    print("\n" + "=" * 78)
    print(txt)
    print("=" * 78)


def brief(obj, n=420):
    s = json.dumps(obj, ensure_ascii=False)
    return s if len(s) <= n else s[:n] + " …"


class Mcp(object):
    """最小 stdio 客户端：一次一行 JSON-RPC，后台线程收帧"""

    def __init__(self):
        self.p = subprocess.Popen([PY, MCP], stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                  stderr=subprocess.DEVNULL, cwd=ROOT)
        self.q = queue.Queue()
        threading.Thread(target=self._reader, daemon=True).start()
        self.n = 0

    def _reader(self):
        for line in self.p.stdout:
            txt = line.decode("utf-8", "ignore").strip()
            if not txt:
                continue
            try:
                self.q.put(json.loads(txt))
            except ValueError:
                continue

    def request(self, method, params=None, timeout=45):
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
        return {"tool": name, "args": arguments, "rpc": r, "isError": res.get("isError", False),
                "text": txt, "body": body}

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


def show(r):
    """打印一次工具调用的入参摘要与结果要点，返回是否成功"""
    b = r["body"]
    err = (r["rpc"] or {}).get("error") or {}
    print("\n  ▸ 调用 %s" % r["tool"])
    print("    入参: %s" % brief(r["args"], 260))
    if err:
        print("    协议错误(%s): %s" % (err.get("code"), err.get("message")))
        return False
    if b.get("status") == "need_input":
        card = b.get("card")
        print("    出卡: cardId=%s  mode=%s  title=%s" % (b.get("cardId"), b.get("mode"), b.get("title")))
        miss = [f.get("name") for f in b.get("fields", []) if f.get("value") in (None, "")]
        if miss:
            print("    待补字段: %s" % "/".join(miss))
        print("    卡片视图: %s" % brief(card or b.get("fields"), 300))
        return True
    if r["isError"]:
        print("    被拒: business code=%s  %s" % (b.get("code"), brief(b.get("detail") or b.get("message"), 200)))
        fails = b.get("failures")
        if fails:
            print("    前置失败: %s" % brief(fails, 400))
        return False
    if b.get("status") == "applied":
        rec = b.get("receipt") or {}
        auth = rec.get("authoritative") or {}
        print("    已执行: traceId=%s  外部回执=%s" % (b.get("traceId"), auth.get("receiptNo") or rec.get("receiptNo")))
        print("    外部权威状态=%s  本体状态=%s" % (auth.get("extState"), auth.get("ontoState")))
        if auth.get("ontoState"):
            MILESTONES.append(auth.get("ontoState"))
            writeback(r.get("_project") or "", auth.get("ontoState"))
        return True
    if "rowCount" in b:
        print("    查询返回: rowCount=%s  regNo=%s  %s ms"
              % (b.get("rowCount"), b.get("regNo"), b.get("elapsedMs")))
        return True
    print("    结果: %s" % brief(b, 300))
    return not r["isError"]


def drive(m, action, user, params, fill=None, label=""):
    """发起动作；若返回填充卡/确认卡则回填或确认，返回 (成功, 最后一次结果)"""
    if label:
        print("\n【%s】%s" % (label, action))
    r = m.call("pmg_act", {"actionId": action, "operatorId": user,
                           "tokenJti": "jti-%s-test" % user, "params": params})
    ok = show(r)
    if r["body"].get("status") != "need_input":
        return ok, r

    card = r["body"]
    cid = card.get("cardId")
    if card.get("mode") != "confirm" and not fill:
        print("    这张卡要人工补字段，本脚本未提供，跳过（可用 pmg_card_submit 手工补）")
        return False, r
    fields = dict(fill or {})
    if card.get("mode") == "confirm":
        fields["_confirm"] = True
    print("\n  ▸ 宿主渲染卡片并交用户补入 → pmg_card_submit")
    r2 = m.call("pmg_card_submit", {"actionId": action, "cardId": cid, "operatorId": user,
                                    "tokenJti": "jti-%s-test" % user, "fields": fields})
    ok2 = show(r2)
    return ok2, r2


def pick_project(m):
    """已签约未首付、且实例库可见的项目；优先挑未签约的（能从签约登记走起）"""
    # 已签约、未首付、且里程碑已推进到首付及以后（否则「里程碑已到首付」形状判不过）
    rows = sql(
        "SELECT p.project_code, p.sign_state FROM t_project p "
        "WHERE p.sign_state='state-sign-signed' "
        "  AND p.milestone IN ('ms-first','ms-accept','ms-final') "
        "  AND NOT EXISTS (SELECT 1 FROM t_ext_fact f "
        "                  WHERE f.domain='first' AND f.project_code=p.project_code) "
        "ORDER BY p.milestone, p.project_code", rows=True)
    if not rows:
        return None, []

    r = m.call("pmg_instances", {
        "sparql": "PREFIX pm: <http://example.org/pmg#> SELECT ?p WHERE { ?p a pm:Project }",
        "operatorId": A_USER, "tokenJti": "jti-%s-test" % A_USER})
    visible = set()
    for row in (r["body"].get("rows") or []):
        iri = row.get("p") or ""
        if iri:
            visible.add(iri.rsplit("/", 1)[-1])
    skipped = [c for c, s in rows if c not in visible]
    for code, state in rows:
        if code in visible:
            return (code, state), skipped
    return None, skipped


MS_ORDER = ["ms-sign", "ms-first", "ms-accept", "ms-final"]
STATE_COL = [("state-sign-", "sign_state"), ("state-first-", "first_state"),
             ("state-accept-", "accept_state"), ("state-final-", "final_state")]


def writeback(code, onto_state):
    """把外部权威状态落到事实库（真实环境由外部业务系统自己写，本演示的外部服务是
    桩，只回权威状态不改事实库，故这里显式补一步，并打印出来）"""
    if not onto_state:
        return
    col = next((c for pre, c in STATE_COL if onto_state.startswith(pre)), None)
    if not col:
        return
    sql("UPDATE t_project SET %s='%s' WHERE project_code='%s'" % (col, onto_state, code))
    print("    ↳ 同步事实库（模拟外部回写）: t_project.%s = %s" % (col, onto_state))

    # 里程碑同步推进（外部系统在阶段完成后推进里程碑）
    if onto_state == "state-first-paid":
        advance_ms(code, "ms-first")
    elif onto_state == "state-accept-passed":
        advance_ms(code, "ms-accept")
    elif onto_state == "state-final-paid":
        advance_ms(code, "ms-final")


def advance_ms(code, target):
    rows = sql("SELECT COALESCE(milestone,'') FROM t_project WHERE project_code='%s'" % code, rows=True)
    cur = rows[0][0] if rows else ""
    cur_i = MS_ORDER.index(cur) if cur in MS_ORDER else -1
    if MS_ORDER.index(target) > cur_i:
        sql("UPDATE t_project SET milestone='%s' WHERE project_code='%s'" % (target, code))
        print("    ↳ 里程碑推进: %s → %s" % (cur or "空", target))


def states(code):
    rows = sql("SELECT sign_state, first_state, accept_state, final_state FROM t_project "
               "WHERE project_code='%s'" % code, rows=True)
    return rows[0] if rows else ["-", "-", "-", "-"]


def main():
    head("T4 全链路演示（统一 MCP 工具层 → 三闸门 → HITL 卡片 → 外部四服务 → 动作日志）")

    try:
        with urllib.request.urlopen(BASE_T3 + "/health", timeout=5) as r:
            h = json.loads(r.read())
        print("门面健康: actions=%s logRows=%s openCards=%s" % (h.get("actions"), h.get("logRows"), h.get("openCards")))
    except Exception as e:
        print("门面未启动（%s）\n请先执行：python graphdb/t3/api.py" % e)
        return 1

    code = sys.argv[1] if len(sys.argv) > 1 else None
    sign_state = None

    m = Mcp()
    try:
        init = m.request("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                        "clientInfo": {"name": "demo-all", "version": "0"}})
        info = ((init.get("result") or {}).get("serverInfo")) or {}
        tools = [t["name"] for t in ((m.request("tools/list").get("result") or {}).get("tools") or [])]
        print("握手: %s %s，可用工具 %d 个：%s" % (info.get("name"), info.get("version"),
                                                len(tools), "/".join(tools)))
        if len(tools) != 8:
            print("工具层异常：期望 8 个，实际 %d 个" % len(tools))
            return 1

        if code:
            rows = sql("SELECT sign_state FROM t_project WHERE project_code='%s'" % code, rows=True)
            if not rows:
                print("\n项目 %s 不在事实库" % code)
                return 1
            sign_state = rows[0][0]
        else:
            picked, skipped = pick_project(m)
            if not picked:
                print("\n没有可用项目（要求已签约或未签约、未首付，且实例库可见）。")
                if skipped:
                    print("以下项目在事实库可用、但实例库（Ontop 映射）看不到：%s" % ", ".join(skipped[:6]))
                print("请先重置演示数据：python graphdb/t3/ext_services.py --seed")
                return 1
            code, sign_state = picked
        print("本次演示项目：%s（当前签约态 %s）" % (code, sign_state))

        # ---------- 阶段一 签约 ----------
        head("阶段一 签约（role-A 负责人；目标态：已签约 state-sign-signed）")
        if sign_state != "state-sign-signed":
            drive(m, "A-01", A_USER, {"projectId": code, "stage": "sign"},
                  fill={"amount": 120000, "date": TODAY, "voucherId": "HT-%s" % TAG,
                        "trackingInfo": "签约会 %s" % TODAY}, label="1.1 签约登记")
            drive(m, "A-04", A_USER, {"projectId": code, "stage": "sign", "amount": 120000,
                                      "date": TODAY, "voucherId": "HT-%s" % TAG,
                                      "bankRef": "BANK-HT-%s" % TAG}, label="1.2 签约完成")
        else:
            print("  项目当前已在「已签约」态 —— 本阶段的状态即为链路起点，不再重复登记")

        # ---------- 阶段二 首付（先只传项目与阶段 → 出卡 → 补入） ----------
        head("阶段二 首付（role-C 财务；目标态：首付已付 state-first-paid）")
        drive(m, "A-05", C_USER, {"projectId": code, "stage": "first"},
              fill={"amount": 48000, "date": TODAY, "voucherId": "SK-%s" % TAG},
              label="2.1 首付登记（故意只传项目与阶段，走卡片补入）")
        drive(m, "A-07", C_USER, {"projectId": code, "stage": "first", "amount": 48000,
                                  "date": TODAY, "voucherId": "SK-%s" % TAG,
                                  "bankRef": "BANK-SK-%s" % TAG}, label="2.2 首付完成")

        # ---------- 阶段三 验收 ----------
        head("阶段三 验收（role-A 负责人；目标态：验收通过 state-accept-passed）")
        drive(m, "A-08", A_USER, {"projectId": code, "stage": "accept",
                                  "trackingInfo": "验收会 %s" % TODAY},
              fill={"amount": 0, "date": TODAY, "voucherId": "YS-%s" % TAG},
              label="3.1 验收登记")
        drive(m, "A-10", A_USER, {"projectId": code, "stage": "accept", "amount": 0,
                                  "date": TODAY, "voucherId": "YS-%s" % TAG,
                                  "bankRef": "BANK-YS-%s" % TAG}, label="3.2 验收完成")

        # ---------- 阶段四 尾款 ----------
        head("阶段四 尾款（role-C 财务；目标态：尾款已付 state-final-paid）")
        drive(m, "A-11", C_USER, {"projectId": code, "stage": "final"},
              fill={"amount": 72000, "date": TODAY, "voucherId": "WK-%s" % TAG},
              label="4.1 尾款登记")
        drive(m, "A-13", C_USER, {"projectId": code, "stage": "final", "amount": 72000,
                                  "date": TODAY, "voucherId": "WK-%s" % TAG,
                                  "bankRef": "BANK-WK-%s" % TAG}, label="4.2 尾款完成")

        # ---------- 收尾：状态、事件分布、留痕回查 ----------
        head("链路收尾：事实库状态 / 动作日志分布 / 回查方式")
        s, f, a, fi = states(code)
        print("  项目 %s 的四阶段状态：" % code)
        print("    签约 %-22s 首付 %-22s 验收 %-22s 尾款 %s" % (s, f, a, fi))
        expect = ["state-sign-signed", "state-first-paid", "state-accept-passed", "state-final-paid"]
        got = [s, f, a, fi]
        print("  期望: %s" % " → ".join(expect))
        print("  实得: %s" % (" → ".join(got) + ("（一致）" if got == expect else "（不一致，见上方被拒原因）")))

        print("\n  动作日志事件分布（t_action_log）：")
        for t, c in sql("SELECT event_type, COUNT(*) FROM t_action_log GROUP BY event_type ORDER BY 2 DESC", rows=True):
            print("    %-16s %s" % (t, c))

        print("\n  留痕回查：")
        print("    卡片轨迹: docker exec -i pmg-mysql mariadb -uroot -ppmg123 -D pmg -e "
              "\"SELECT ts,event_type,outcome,detail FROM t_action_log WHERE card_id='<cardId>' ORDER BY log_id\"")
        print("    项目轨迹: docker exec -i pmg-mysql mariadb -uroot -ppmg123 -D pmg -e "
              "\"SELECT ts,action_id,event_type,outcome,trace_id FROM t_action_log "
              "WHERE project_code='%s' ORDER BY log_id\"" % code)
        print("    开放卡:   python - <<'P'\n              import json,urllib.request as u\n"
              "              print(json.load(u.urlopen('http://127.0.0.1:7320/pmg/kinetic/v1/cards?state=open')))\n            P")
    finally:
        m.close()

    print("\n演示结束。四阶段小程序标签：%s" % (TAG))
    return 0


if __name__ == "__main__":
    sys.exit(main())
