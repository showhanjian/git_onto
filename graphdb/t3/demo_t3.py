# -*- coding: utf-8 -*-
"""T3 手工验证脚本：一条命令走完 T3 的主要判定分支（可反复运行）

前置（三样都必须在跑）：
    docker start pmg-mysql            # 事实库 / 日志库
    python graphdb/t3/ext_services.py --serve   # 外部四服务 7311-7314
    python graphdb/t3/api.py                    # 受控行动 7303
    （GraphDB 7200 需在跑，用于本体判据与形状查询）

用法：
    python graphdb/t3/demo_t3.py                # 自动挑一个「已签约未首付」项目
    python graphdb/t3/demo_t3.py 220385-25073   # 指定项目

脚本只做「读 + 正常业务写入」，不改本体、不删数据；每次运行会消耗一张卡、
在 t_action_log 留下轨迹，属预期行为。
"""

import json
import os
import subprocess
import sys
import urllib.error
import urllib.request

BASE = os.environ.get("T3_BASE", "http://127.0.0.1:7303")
DB = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123",
      "-D", "pmg", "-N", "-B"]

ROLE_A = ["role-A"]
ROLE_B = ["role-B"]
ROLE_C = ["role-C"]


def sql(stmt, rows=False):
    p = subprocess.run(DB, input=stmt + "\n", capture_output=True, text=True, encoding="utf-8")
    if p.returncode != 0:
        raise RuntimeError((p.stderr or "").strip()[:300])
    out = (p.stdout or "").strip()
    if not rows:
        return out
    return [l.split("\t") for l in out.split("\n") if l]


def call(path, body=None, method="POST"):
    data = None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(BASE + path, data=data, method=method,
                                 headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e:
        raw = e.read()
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw.decode("utf-8", "ignore")[:300]}


def show(title, req, st, resp, note=""):
    print("\n" + "-" * 78)
    print(title)
    if req is not None:
        print("  请求: " + json.dumps(req, ensure_ascii=False))
    print("  响应(%s): %s" % (st, json.dumps(resp, ensure_ascii=False)[:900]))
    if note:
        print("  解读: " + note)


def op(uid, roles):
    """身份只由令牌解析：角色取自 t_user_token，不再由请求体自报。"""
    return {"id": uid, "tokenJti": "jti-%s-test" % uid}


def pick_project():
    rows = sql(
        "SELECT p.project_code FROM t_project p "
        "WHERE p.sign_state='state-sign-signed' "
        "  AND NOT EXISTS (SELECT 1 FROM t_ext_fact f "
        "                  WHERE f.domain='first' AND f.project_code=p.project_code) "
        "ORDER BY p.project_code LIMIT 1", rows=True)
    if not rows:
        print("没有「已签约未首付」的项目可用，请先跑 python graphdb/t3/ext_services.py --seed")
        return None
    return rows[0][0]


def main():
    print("=" * 78)
    print("T3 链路手工验证（受控行动 :7303 → 三闸门 → HITL 卡片 → 外部服务 → 动作日志）")
    print("=" * 78)

    # ---------- 0 健康 ----------
    try:
        st, h = call("/health", method="GET")
    except Exception as e:
        print("受控行动未启动：%s" % e)
        print("请先执行：python graphdb/t3/api.py")
        return 1
    show("【0】受控行动健康检查", None, st, h,
         "actions=13 说明本体 13 个动力层动作已加载；logRows 为动作日志累计行数")

    P = sys.argv[1] if len(sys.argv) > 1 else pick_project()
    if not P:
        return 1
    print("\n本次演示项目：%s" % P)

    # ---------- 1 授权闸门：无权限直接拒，不出卡、不出网 ----------
    req = {"operator": op("guanli01", ROLE_B),
           "params": {"requestId": "demo-q1", "projectId": P, "stage": "sign",
                      "changes": "amount=1"}}
    st, r = call("/pmg/kinetic/v1/actions/A-02", req)
    show("【1】角色越权：role-B（管理者）执行 A-02 签约变更",
         req, st, r,
         "403 prohibition = ODRL 禁令生效；此时既没有卡片，也没有转发外部服务")

    # ---------- 2 参数闸门：缺字段 → 出填充卡（而非报错） ----------
    req = {"operator": op("caiwu01", ROLE_C),
           "params": {"projectId": P, "stage": "first"}}
    st, r = call("/pmg/kinetic/v1/actions/A-05", req)
    card_id = r.get("cardId")
    show("【2】参数不全：A-05 首付登记只传 projectId/stage",
         req, st, r,
         "need_input + mode=fill = 本体形状判出缺 amount/date/voucherId，"
         "转成卡片交人补；fields 是给前端渲染的字段规格")

    # ---------- 3 卡片回填：补齐 → 过前置 → 调外部 → 落日志 ----------
    if card_id:
        req = {"operator": op("caiwu01", ROLE_C), "cardId": card_id,
               "fields": {"amount": 8000, "date": "2026-12-14", "voucherId": "INV-DEMO-001"}}
        st, r = call("/pmg/kinetic/v1/actions/A-05/card", req)
        show("【3】卡片回填并确认", req, st, r,
             "status=applied 表示三闸门全过、外部受理成功；"
             "receipt.authoritative.ontoState 是外部系统回写的权威状态")

        # ---------- 4 卡片一次性 ----------
        st, r2 = call("/pmg/kinetic/v1/actions/A-05/card", req)
        show("【4】同一张卡再提交一次（模拟双击 / 重放）", req, st, r2,
             "409 card_consumed = 日志表 UNIQUE(card_id,event_type) 挡住第二次消费")

        # ---------- 5 轨迹还原 ----------
        st, lg = call("/log/" + card_id, method="GET")
        show("【5】从动作日志还原这张卡的完整轨迹", None, st, lg,
             "卡片不落状态表，状态由事件推导：有 issue 无 consumed 且未过期即为 open")

    # ---------- 6 前置闸门：已签约的项目不能再做「签约完成」 ----------
    signed = sql("SELECT project_code FROM t_project WHERE sign_state='state-sign-signed' "
                 "ORDER BY project_code LIMIT 1", rows=True)
    if signed:
        PP = signed[0][0]
        req = {"operator": op("fzr02", ROLE_A),
               "params": {"projectId": PP, "stage": "sign", "amount": 1000,
                          "date": "2026-12-14", "voucherId": "HT-DEMO-002"}}
        st, r = call("/pmg/kinetic/v1/actions/A-04", req)
        if r.get("status") == "need_input":
            st, r = call("/pmg/kinetic/v1/actions/A-04/card",
                         {"operator": op("fzr02", ROLE_A),
                          "cardId": r["cardId"], "fields": {"_confirm": True}})
        show("【6】前置不满足：对已签约项目 %s 再做「签约完成」" % PP,
             req, st, r,
             "guard_unmet + failures[].shape 指向形状编号，"
             "判定依据全部来自本体形状，不是代码里写死的规则；"
             "skipped 表示该形状在实例库缺数据、本次判不了，不做硬拒")

    print("\n" + "=" * 78)
    print("验证完毕。动作日志现状：")
    rows = sql("SELECT event_type, COUNT(*) FROM t_action_log GROUP BY event_type", rows=True)
    for t, c in rows:
        print("  %-16s %s" % (t, c))
    print("\n看明细：docker exec -i pmg-mysql mariadb -uroot -ppmg123 -D pmg "
          "-e \"SELECT ts,event_type,action_id,project_code,outcome FROM t_action_log "
          "ORDER BY log_id DESC LIMIT 10\"")
    print("=" * 78)
    return 0


if __name__ == "__main__":
    sys.exit(main())
