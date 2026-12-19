# -*- coding: utf-8 -*-
"""T4 全链路演示：经统一 MCP 工具层把「签约 → 首付 → 验收 → 尾款」推进到尾款已付

这不是测试，只做演示：每步打印工具名、入参摘要、结果（回执号 / 外部权威状态 /
本体状态）或拒绝原因；不做断言，退出码只反映「链路是否走完」。

前置（都在跑）：
    docker start pmg-mysql
    python graphdb/t1/t1_service.py              # 7301 定义库
    python graphdb/t2/t2_service.py              # 7302 实例库
    python graphdb/t3/ext_services.py --serve    # 7311-7314 外部四服务
    python graphdb/t3/api.py                     # 7303 受控行动
    # GraphDB 7200 需在跑（本体判据与形状）

用法：
    python graphdb/demo/demo_all.py                # 自动挑项目（按还剩几段从少到多）
    python graphdb/demo/demo_all.py 12             # 指定项目（内部序号 t_project.id）
    python graphdb/demo/demo_all.py 220385-25067   # 也可用业务编号 projectCode，自动换算内部序号
    python graphdb/demo/demo_all.py --reset        # 把一条已走完的链路退回起点，供再演示

说明：
  · 脚本按项目当前四阶段状态决定跑哪几步：已完成的阶段直接跳过，不硬跑注定失败的步；
  · 外部四服务是桩，只回权威状态、不写事实库；脚本把权威状态显式回写事实库
    （打印为「同步事实库」），否则下一段的形状判定看不到上一段的结果；
  · 每次运行会真实写外部桩与事实库，属预期行为。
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
BASE_T3 = os.environ.get("T3_BASE", "http://127.0.0.1:7303")

# 角色：签约与验收由负责人（role-A）做，首付与尾款由财务（role-C）做
A_USER, C_USER = "fzr01", "caiwu01"
TODAY = datetime.date.today().isoformat()
TAG = "DEMO-%s" % datetime.datetime.now().strftime("%m%d%H%M%S")
CUR = {"id": None, "code": None}   # 当前演示项目：内部序号（t_project.id）与业务编号
MS_ORDER = ["ms-sign", "ms-first", "ms-accept", "ms-final"]
STATE_COL = [("state-sign-", "sign_state"), ("state-first-", "first_state"),
             ("state-accept-", "accept_state"), ("state-final-", "final_state")]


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
        print("    出卡: cardId=%s  mode=%s  title=%s" % (b.get("cardId"), b.get("mode"), b.get("title")))
        miss = [f.get("name") for f in b.get("fields", []) if f.get("value") in (None, "")]
        if miss:
            print("    待补字段: %s" % "/".join(miss))
        print("    卡片视图: %s" % brief(b.get("card") or b.get("fields"), 300))
        return True
    if r["isError"]:
        print("    被拒: business code=%s  %s"
              % (b.get("code"), brief(b.get("detail") or b.get("message"), 200)))
        if b.get("failures"):
            print("    前置失败: %s" % brief(b["failures"], 400))
        return False
    if b.get("status") == "applied":
        rec = b.get("receipt") or {}
        auth = rec.get("authoritative") or {}
        print("    已执行: traceId=%s  外部回执=%s"
              % (b.get("traceId"), auth.get("receiptNo") or rec.get("receiptNo")))
        print("    外部权威状态=%s  本体状态=%s" % (auth.get("extState"), auth.get("ontoState")))
        if auth.get("ontoState"):
            writeback(CUR["id"], auth.get("ontoState"))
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


# ---------- 事实库状态 / 外部回写 ----------

def _pid(pid):
    """内部序号（t_project.id）是 BIGINT，拼 SQL 前只接受纯数字。"""
    s = str(pid if pid is not None else "").strip()
    if not s.isdigit():
        raise RuntimeError("内部序号须为数字：%r" % (pid,))
    return s


def writeback(pid, onto_state):
    """把外部权威状态落到事实库（真实环境由外部业务系统自己写；本演示的外部服务是桩，
    只回权威状态不写事实库，故显式补一步并打印出来）"""
    if not pid or not onto_state:
        return
    col = next((c for pre, c in STATE_COL if onto_state.startswith(pre)), None)
    if not col:
        return
    sql("UPDATE t_project SET %s='%s' WHERE id=%s" % (col, onto_state, _pid(pid)))
    print("    ↳ 同步事实库（模拟外部回写）: t_project.%s = %s（id=%s）" % (col, onto_state, pid))
    if onto_state == "state-first-paid":
        advance_ms(pid, "ms-first")
    elif onto_state == "state-accept-passed":
        advance_ms(pid, "ms-final")     # 验收通过后下一段是尾款，里程碑记为 ms-final
    elif onto_state == "state-final-paid":
        advance_ms(pid, "ms-final")


def advance_ms(pid, target):
    rows = sql("SELECT COALESCE(milestone,'') FROM t_project WHERE id=%s" % _pid(pid), rows=True)
    cur = rows[0][0] if rows else ""
    cur_i = MS_ORDER.index(cur) if cur in MS_ORDER else -1
    if MS_ORDER.index(target) > cur_i:
        sql("UPDATE t_project SET milestone='%s' WHERE id=%s" % (target, _pid(pid)))
        print("    ↳ 里程碑推进: %s → %s" % (cur or "空", target))


def states(pid):
    rows = sql("SELECT CONCAT_WS('|', COALESCE(sign_state,''), COALESCE(first_state,''), "
               "COALESCE(accept_state,''), COALESCE(final_state,'')) FROM t_project "
               "WHERE id=%s" % _pid(pid), rows=True)
    return rows[0][0].split("|") if rows else ["", "", "", ""]


def milestone_of(pid):
    rows = sql("SELECT COALESCE(milestone,'') FROM t_project WHERE id=%s" % _pid(pid), rows=True)
    return rows[0][0] if rows else ""


def project_identity(pid):
    """返回 (id, projectCode, projectName)；不存在返回 None。"""
    rows = sql("SELECT id, COALESCE(project_code,''), COALESCE(project_name,'') FROM t_project "
               "WHERE id=%s" % _pid(pid), rows=True)
    return rows[0] if rows else None


def resolve_project(arg):
    """命令行参数：纯数字视为内部序号；否则按业务编号 projectCode 换算内部序号。"""
    a = str(arg or "").strip()
    if not a:
        return None
    if a.isdigit():
        return a
    rows = sql("SELECT id FROM t_project WHERE project_code='%s' LIMIT 1"
               % a.replace("\\", "\\\\").replace("'", "''"), rows=True)
    return rows[0][0] if rows else None


def visible_codes(m):
    r = m.call("pmg_instances", {
        "sparql": "PREFIX pm: <http://example.org/pmg#> SELECT ?p WHERE { ?p a pm:Project }",
        "operatorId": A_USER, "tokenJti": "jti-%s-test" % A_USER})
    out = set()
    for row in (r["body"].get("rows") or []):
        iri = row.get("p") or ""
        if iri:
            out.add(iri.rsplit("/", 1)[-1])
    return out


def rank_of(sign, first, accept, final, ms):
    """0=四段全做 1=从首付完成起步 2=验收+尾款 3=只尾款 None=不在可演示范围"""
    if sign != "state-sign-signed":
        return None
    if first in ("", "state-first-unpaid") and accept == "" and final in ("", "state-final-unpaid"):
        if ms == "ms-first":
            return 0
        if ms == "ms-sign":
            return 1
    if first == "state-first-paid" and accept == "" and ms == "ms-first":
        return 2
    if accept == "state-accept-passed" and final != "state-final-paid" and ms == "ms-accept":
        return 3
    return None


def pick_project(m):
    rows = sql("SELECT CONCAT_WS('|', id, COALESCE(project_code,''), COALESCE(milestone,''), "
               "COALESCE(sign_state,''), COALESCE(first_state,''), COALESCE(accept_state,''), "
               "COALESCE(final_state,'')) FROM t_project ORDER BY id", rows=True)
    rows = [r[0].split("|") for r in rows if r]
    vis = visible_codes(m)
    cands, hidden = [], []
    for pid, code, ms, sign, first, accept, final in rows:
        rk = rank_of(sign, first, accept, final, ms)
        if rk is None:
            continue
        (cands if pid in vis else hidden).append((rk, int(pid), pid, code, ms, first, accept, final))
    cands.sort()
    if not cands:
        return None, [h[2] + ("(%s)" % h[3] if h[3] else "") for h in hidden]
    _, _, pid, code, ms, first, accept, final = cands[0]
    return (pid, code, ms, first, accept, final), [h[2] + ("(%s)" % h[3] if h[3] else "") for h in hidden]


def do_reset():
    """把一条已走完（尾款已付）的项目退回链路起点，供再演示"""
    rows = sql("SELECT p.id, COALESCE(p.project_code,'') FROM t_project p WHERE p.sign_state='state-sign-signed' "
               "AND p.final_state='state-final-paid' AND EXISTS "
               "(SELECT 1 FROM t_ext_fact f WHERE f.domain='contract' AND f.project_id=p.id) "
               "ORDER BY p.id LIMIT 1", rows=True)
    if not rows:
        print("没有可用于重置的项目（需要一个已签约、尾款已付、且外部合同事实齐全的项目）")
        return 1
    pid, code = rows[0][0], rows[0][1]
    sql("UPDATE t_project SET first_state=NULL, first_amount=NULL, first_date=NULL, "
        "accept_state=NULL, accept_amount=NULL, accept_date=NULL, "
        "final_state=NULL, final_amount=NULL, final_date=NULL, milestone='ms-first' "
        "WHERE id=%s" % _pid(pid))
    sql("DELETE FROM t_ext_fact WHERE project_id=%s AND domain IN ('first','acceptance','final')" % _pid(pid))
    print("已重置项目 内部序号=%s（编号 %s）到链路起点：签约已签、里程碑 ms-first、首付/验收/尾款清空，"
          "并删掉它的 first/acceptance/final 外部事实。" % (pid, code or "空"))
    print("再跑一次：python graphdb/demo/demo_all.py %s" % pid)
    return 0


def main():
    head("T4 全链路演示（统一 MCP 工具层 → 三闸门 → HITL 卡片 → 外部四服务 → 动作日志）")

    if "--reset" in sys.argv:
        return do_reset()

    try:
        with urllib.request.urlopen(BASE_T3 + "/health", timeout=5) as r:
            h = json.loads(r.read())
        print("受控行动健康: actions=%s logRows=%s openCards=%s"
              % (h.get("actions"), h.get("logRows"), h.get("openCards")))
    except Exception as e:
        print("受控行动未启动（%s）\n请先执行：python graphdb/t3/api.py" % e)
        return 1

    want = [a for a in sys.argv[1:] if not a.startswith("-")]
    arg = want[0] if want else None
    pid = None

    m = Mcp()
    try:
        init = m.request("initialize", {"protocolVersion": "2024-11-05", "capabilities": {},
                                        "clientInfo": {"name": "demo-all", "version": "0"}})
        info = ((init.get("result") or {}).get("serverInfo")) or {}
        tools = [t["name"] for t in ((m.request("tools/list").get("result") or {}).get("tools") or [])]
        print("握手: %s %s，可用工具 %d 个：%s" % (info.get("name"), info.get("version"),
                                                len(tools), "/".join(tools)))
        if len(tools) != 6:
            print("工具层异常：期望 6 个，实际 %d 个" % len(tools))
            return 1
        resources = [r["uri"] for r in ((m.request("resources/list").get("result") or {}).get("resources") or [])]
        print("发现模板 %d 个：%s" % (len(resources), "/".join(resources)))

        sign = first = accept = final = ms = code = ""
        if arg:
            pid = resolve_project(arg)
            if not pid:
                print("\n项目 %s 不在事实库（既非内部序号，也未匹配到 projectCode）" % arg)
                return 1
            ident = project_identity(pid)
            if not ident:
                print("\n项目内部序号 %s 不在事实库" % pid)
                return 1
            code = ident[1]
            sign, first, accept, final = states(pid)
            ms = milestone_of(pid)
        else:
            picked, hidden = pick_project(m)
            if not picked:
                print("\n没有可推进的项目。")
                if hidden:
                    print("（以下项目在事实库可推进，但实例库 Ontop 映射看不到：%s）" % ", ".join(hidden[:6]))
                print("重置一条已走完的链路再演示：python graphdb/demo/demo_all.py --reset")
                return 1
            pid, code, ms, first, accept, final = picked
            sign = "state-sign-signed"
        CUR["id"], CUR["code"] = pid, code
        print("本次演示项目：内部序号 %s（项目编号 %s）" % (pid, code or "空"))
        print("当前状态：签约=%s（里程碑 %s） 首付=%s 验收=%s 尾款=%s"
              % (sign, ms or "空", first or "空", accept or "空", final or "空"))

        # ---------- 阶段一 签约 ----------
        head("阶段一 签约（role-A 负责人；目标态：已签约 state-sign-signed）")
        if sign == "state-sign-signed":
            print("  项目已在「已签约」态 —— 这就是链路起点，不再重复登记/完成")
        else:
            ident = project_identity(pid) or [pid, code, ""]
            pname = ident[2] or ("演示项目 %s" % TAG)
            pcode = code or ("DEMO-%s" % pid)
            a1 = {"projectId": pid, "projectName": pname, "projectCode": pcode, "stage": "sign"}
            drive(m, "A-01", A_USER, a1,
                  fill={"amount": 120000, "date": TODAY, "voucherId": "HT-%s" % TAG,
                        "trackingInfo": "签约会 %s" % TODAY}, label="1.1 签约登记")
            drive(m, "A-04", A_USER, {"projectId": pid, "projectName": pname,
                                      "projectCode": pcode, "stage": "sign", "amount": 120000,
                                      "date": TODAY, "voucherId": "HT-%s" % TAG,
                                      "bankRef": "BANK-HT-%s" % TAG}, label="1.2 签约完成")

        # ---------- 阶段二 首付 ----------
        head("阶段二 首付（role-C 财务；目标态：首付已付 state-first-paid）")
        if first == "state-first-paid":
            print("  首付已付，跳过本阶段")
        else:
            if first == "":
                drive(m, "A-05", C_USER, {"projectId": pid, "stage": "first"},
                      fill={"amount": 48000, "date": TODAY, "voucherId": "SK-%s" % TAG},
                      label="2.1 首付登记（故意只传项目与阶段，走卡片补入）")
            else:
                print("  首付已登记未收款（%s），跳过登记直接做完成" % first)
            drive(m, "A-07", C_USER, {"projectId": pid, "stage": "first", "amount": 48000,
                                      "date": TODAY, "voucherId": "SK-%s" % TAG,
                                      "bankRef": "BANK-SK-%s" % TAG}, label="2.2 首付完成")

        # ---------- 阶段三 验收 ----------
        head("阶段三 验收（role-A 负责人；目标态：验收通过 state-accept-passed）")
        if accept == "state-accept-passed":
            print("  验收已通过，跳过本阶段")
        else:
            if accept == "":
                drive(m, "A-08", A_USER, {"projectId": pid, "stage": "accept",
                                          "trackingInfo": "验收会 %s" % TODAY},
                      fill={"amount": 5000, "date": TODAY, "voucherId": "YS-%s" % TAG},
                      label="3.1 验收登记")
            else:
                print("  验收已登记未通过（%s），跳过登记直接做完成" % accept)
            drive(m, "A-10", A_USER, {"projectId": pid, "stage": "accept", "amount": 5000,
                                      "date": TODAY, "voucherId": "YS-%s" % TAG,
                                      "bankRef": "BANK-YS-%s" % TAG}, label="3.2 验收完成")

        # ---------- 阶段四 尾款 ----------
        head("阶段四 尾款（role-C 财务；目标态：尾款已付 state-final-paid）")
        if final == "state-final-paid":
            print("  尾款已付，跳过本阶段")
        else:
            if final == "":
                drive(m, "A-11", C_USER, {"projectId": pid, "stage": "final"},
                      fill={"amount": 72000, "date": TODAY, "voucherId": "WK-%s" % TAG},
                      label="4.1 尾款登记")
            else:
                print("  尾款已登记未收款（%s），跳过登记直接做完成" % final)
            drive(m, "A-13", C_USER, {"projectId": pid, "stage": "final", "amount": 72000,
                                      "date": TODAY, "voucherId": "WK-%s" % TAG,
                                      "bankRef": "BANK-WK-%s" % TAG}, label="4.2 尾款完成")

        # ---------- 收尾 ----------
        head("链路收尾：事实库状态 / 动作日志分布 / 回查方式")
        s, f, a, fi = states(pid)
        print("  项目 内部序号=%s（编号 %s）的四阶段状态：" % (pid, code or "空"))
        print("    签约 %-22s 首付 %-22s 验收 %-22s 尾款 %s" % (s, f or "空", a or "空", fi or "空"))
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
              "WHERE project_id=%s ORDER BY log_id\"" % _pid(pid))
        print("    开放卡:   curl -s 'http://127.0.0.1:7303/pmg/kinetic/v1/cards?state=open' | python -m json.tool")
    finally:
        m.close()

    print("\n演示结束（本次标签 %s）。再演示一次：python graphdb/demo/demo_all.py"
          "（若已无可推进项目，先 python graphdb/demo/demo_all.py --reset）" % TAG)
    return 0


if __name__ == "__main__":
    sys.exit(main())
