# -*- coding: utf-8 -*-
"""PMG 动力层：四个外部服务的最小实现（mock）

四个服务、各 3 个端点（登记/变更/完成），共用一张 t_ext_fact：
  contract    7311  POST /contracts/{id}/draft      /amend      /confirm
  first       7312  POST /receipts/{id}/expect      /amend      /confirm
  acceptance  7313  POST /acceptances/{id}/create   /amend      /confirm
  final       7314  POST /receipts/{id}/expect      /amend      /confirm
对账用：GET /facts/{id}（各服务同一路由）
{id} = 项目内部序号（t_project.id）。projectCode 是业务编号（可空，登记/变更可空，签约完成必须确认）；
projectName 为项目名称（支持中文）。

只用标准库；数据库经 docker exec pmg-mysql 执行（宿主机无 mariadb 客户端，无 DB 驱动）。

用法：
  python graphdb/t3/ext_services.py --init          # 建表
  python graphdb/t3/ext_services.py --seed          # 从 t_project 灌初始事实
  python graphdb/t3/ext_services.py                 # 起四个服务
  python graphdb/t3/ext_services.py --init --seed   # 建表并灌数据
"""
import argparse
import json
import re
import subprocess
import sys
import threading
import uuid
from datetime import datetime, date
from decimal import Decimal, InvalidOperation
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

DB_ARGS = ["docker", "exec", "-i", "pmg-mysql", "mariadb", "-uroot", "-ppmg123", "-D", "pmg", "-N", "-B"]
SQL_LOCK = threading.Lock()

ID_RE = re.compile(r"^\d{1,20}$")                                   # 内部序号（t_project.id）
CODE_RE = re.compile(r"^[A-Za-z0-9_.\-]{1,64}$")                    # 项目编号（可空，非空时校验，编号类 ASCII）
DOC_RE = re.compile(r"^[A-Za-z0-9_.\-/]{1,64}$")
DATE_RE = re.compile(r"^\d{4}-\d{2}-\d{2}$")

# domain -> (服务名, 系统名, 状态映射, 完成态)
DOMAINS = {
    "contract": {
        "port": 7311, "system": "contract", "label": "合同服务",
        "map": {"draft": "state-sign-unsigned", "effective": "state-sign-signed", "void": "state-sign-void"},
        "final": "effective", "start": "draft",
    },
    "first": {
        "port": 7312, "system": "fund", "label": "资金服务·首付",
        "map": {"expecting": "state-first-unpaid", "received": "state-first-paid"},
        "final": "received", "start": "expecting",
    },
    "acceptance": {
        "port": 7313, "system": "acceptance", "label": "验收服务",
        "map": {"pending": "state-accept-pending", "passed": "state-accept-passed"},
        "final": "passed", "start": "pending",
    },
    "final": {
        "port": 7314, "system": "fund", "label": "资金服务·尾款",
        "map": {"expecting": "state-final-unpaid", "received": "state-final-paid"},
        "final": "received", "start": "expecting",
    },
}


# ---------------- DB ----------------

def sql(query, want_rows=False):
    """执行 SQL。字符串只作金拼接前的白名单校验，不接收任意输入。"""
    with SQL_LOCK:
        p = subprocess.run(DB_ARGS, input=query, capture_output=True, text=True, encoding="utf-8")
    if p.returncode != 0:
        raise RuntimeError((p.stderr or "").replace("Warning: ", "").strip() or "sql failed")
    if not want_rows:
        return []
    rows = []
    for line in (p.stdout or "").splitlines():
        if not line.strip():
            continue
        rows.append(line.split("\t"))
    return rows


def q(v):
    """NULL 或单引号转义后的字面量。"""
    if v is None or v == "":
        return "NULL"
    if isinstance(v, (int, float, Decimal)):
        return str(v)
    return "'" + str(v).replace("\\", "\\\\").replace("'", "''") + "'"


def init_table():
    ddl = open(__file__.replace("ext_services.py", "sql/01-ext-fact.sql"), encoding="utf-8").read()
    sql(ddl)
    print("[init] t_ext_fact 已就绪")


def seed():
    rows = sql(
        "SELECT id, COALESCE(project_code,''), COALESCE(sign_state,''), COALESCE(sign_amount,''), COALESCE(sign_date,''),"
        " COALESCE(first_state,''), COALESCE(first_amount,''), COALESCE(first_date,''),"
        " COALESCE(accept_state,''), COALESCE(accept_amount,''), COALESCE(accept_date,''),"
        " COALESCE(final_state,''), COALESCE(final_amount,''), COALESCE(final_date,'')"
        " FROM t_project ORDER BY id;", want_rows=True)
    stmts, n = [], {k: 0 for k in DOMAINS}
    for r in rows:
        while len(r) < 14:
            r.append("")
        pid, code = r[0], r[1] or None
        tag = code or ("P" + pid)
        # 签约
        sign_state = r[2]
        st = "effective" if sign_state == "state-sign-signed" else ("void" if sign_state == "state-sign-void" else "draft")
        stmts.append(_upsert("contract", pid, code, st, r[3], r[4], "HT-" + tag, None, None)); n["contract"] += 1
        # 首付
        if r[5] or r[6]:
            st = "received" if (r[5] == "state-first-paid") else "expecting"
            stmts.append(_upsert("first", pid, code, st, r[6], r[7], "INV1-" + tag, "BR-" + tag if st == "received" else None, None)); n["first"] += 1
        # 验收
        if r[8] or r[9]:
            st = "passed"
            stmts.append(_upsert("acceptance", pid, code, st, r[9], r[10], "ACC-" + tag, None, "pass")); n["acceptance"] += 1
        # 尾款
        if r[11] or r[12]:
            st = "received" if (r[11] == "state-final-paid") else "expecting"
            stmts.append(_upsert("final", pid, code, st, r[12], r[13], "INV2-" + tag, "BR2-" + tag if st == "received" else None, None)); n["final"] += 1
    if stmts:
        sql("START TRANSACTION;\n" + "\n".join(stmts) + "\nCOMMIT;")
    print("[seed] 写入事实行：", n)


def _upsert(domain, pid, code, state, amount, biz_date, doc_no, bank_ref, conclusion):
    onto = DOMAINS[domain]["map"].get(state)
    seed_receipt = "SEED-%s-%s" % (domain.upper()[:4], pid)
    return ("REPLACE INTO t_ext_fact (domain, project_id, project_code, state, onto_state, amount, biz_date,"
            " doc_no, bank_ref, conclusion, ver, idem_key, receipt_no) VALUES ("
            f"{q(domain)}, {int(pid)}, {q(code)}, {q(state)}, {q(onto)}, {q(amount or None)}, {q(biz_date or None)},"
            f" {q(doc_no)}, {q(bank_ref)}, {q(conclusion)}, 1, NULL, {q(seed_receipt)});")


# ---------------- 业务 ----------------

class Reject(Exception):
    def __init__(self, http, code, message, detail=None):
        self.http, self.code, self.message, self.detail = http, code, message, detail or {}


def nz(v):
    """mariadb -B 把 NULL 打成字面量 'NULL'，统一还原。"""
    return None if v in ("", "NULL") else v


def fetch(domain, pid):
    if not ID_RE.match(str(pid or "")):
        return None
    rows = sql(f"SELECT state, onto_state, amount, biz_date, doc_no, bank_ref, conclusion, ver,"
               f" COALESCE(idem_key,''), COALESCE(receipt_no,''), COALESCE(project_code,'') FROM t_ext_fact"
               f" WHERE domain={q(domain)} AND project_id={int(pid)};", want_rows=True)
    if not rows:
        return None
    k = ["state", "onto_state", "amount", "biz_date", "doc_no", "bank_ref", "conclusion", "ver",
         "idem_key", "receipt_no", "project_code"]
    row = dict(zip(k, rows[0]))
    for key in ("onto_state", "amount", "biz_date", "doc_no", "bank_ref", "conclusion", "idem_key",
                "receipt_no", "project_code"):
        row[key] = nz(row[key])
    row["ver"] = int(row["ver"])
    return row


def _amount(v):
    try:
        d = Decimal(str(v))
    except (InvalidOperation, TypeError):
        raise Reject(400, "param_invalid", "amount 不是合法数值")
    if d <= 0:
        raise Reject(400, "param_invalid", "amount 须大于 0")
    return d.quantize(Decimal("0.01"))


def _date(v):
    if not DATE_RE.match(str(v or "")):
        raise Reject(400, "param_invalid", "date 须为 YYYY-MM-DD")
    return str(v)


def _doc(v, name):
    if not DOC_RE.match(str(v or "")):
        raise Reject(400, "param_invalid", f"{name} 缺失或含非法字符")
    return str(v)


def _project_name(v):
    """项目名称：支持中文，1..256 字，禁控制字符。"""
    s = str(v if v is not None else "").strip()
    if not (1 <= len(s) <= 256) or any(ord(ch) < 32 for ch in s):
        raise Reject(400, "param_invalid", "projectName 非法（1..256 字，禁控制字符）")
    return s


def _project_code(v):
    """项目编号：可空；非空时必须是 1..64 位编号类 ASCII 字符（字母数字 _ . -）。"""
    if v is None:
        return None
    s = str(v).strip()
    if s == "":
        return None
    if not CODE_RE.match(s):
        raise Reject(400, "param_invalid", "projectCode 非法（非空时须为 1..64 位字母数字_.-）")
    return s


def handle(domain, verb, pid, body, headers):
    """verb: register|amend|confirm|void  → 返回 (http, payload)

    路由键为项目内部序号 projectId（t_project.id）；projectCode 是业务编号（可空），
    projectName 是项目名称（支持中文）。签约完成（contract confirm）必须确认 projectCode 非空。
    """
    cfg = DOMAINS[domain]
    if not ID_RE.match(str(pid or "")):
        raise Reject(400, "param_invalid", "projectId 须为内部序号（数字）")
    idem = (headers.get("Idempotency-Key") or "").strip()
    if not idem:
        raise Reject(400, "param_invalid", "缺少 Idempotency-Key")
    row = fetch(domain, pid)
    amount = _amount(body.get("amount")) if body.get("amount") not in (None, "") else None
    code_in = _project_code(body.get("projectCode"))
    name_in = _project_name(body.get("projectName")) if body.get("projectName") not in (None, "") else None

    # 幂等重放：同键 → 原回执
    if row and row["idem_key"] == idem:
        return 200, _receipt(domain, pid, row, replayed=True)

    if_match = (headers.get("If-Match") or "").strip()
    if if_match and row and if_match != str(row["ver"]):
        raise Reject(409, "version_conflict", "版本不一致", {"expectedVersion": row["ver"], "ifMatch": if_match})

    cur_code = row["project_code"] if row else None
    final_state = cfg["final"]
    if verb == "register":
        if row:
            raise Reject(409, "state_conflict", "已存在，不能重复登记", {"state": row["state"]})
        if domain == "contract" and not name_in:
            raise Reject(400, "param_invalid", "projectName 缺失")
        st = cfg["start"]
        vals = dict(state=st, amount=amount, biz_date=_date(body.get("date")) if body.get("date") else None,
                    doc_no=_doc(body.get("docNo"), "docNo"), bank_ref=None, conclusion=None,
                    project_code=code_in)
    elif verb == "amend":
        if not row:
            raise Reject(409, "state_conflict", "尚无登记，不能变更")
        if row["state"] == final_state:
            raise Reject(409, "state_conflict", "已终态，不能变更", {"state": row["state"]})
        vals = dict(state=row["state"], amount=amount or Decimal(row["amount"] or 0),
                    biz_date=_date(body.get("date")) if body.get("date") else row["biz_date"],
                    doc_no=_doc(body.get("docNo") or row["doc_no"], "docNo"),
                    bank_ref=row["bank_ref"], conclusion=row["conclusion"],
                    project_code=(code_in if code_in is not None else cur_code))
    elif verb == "void":
        # 作废：仅合同服务；已登记、未作废才能作废。reason 落 conclusion 便于对账
        if domain != "contract":
            raise Reject(400, "param_invalid", "仅合同服务支持作废")
        if not row:
            raise Reject(409, "state_conflict", "尚无登记，不能作废")
        if row["state"] == "void":
            raise Reject(409, "duplicate", "已作废，不能重复作废", {"state": row["state"]})
        vals = dict(state="void", amount=row["amount"], biz_date=row["biz_date"],
                    doc_no=row["doc_no"], bank_ref=None,
                    conclusion=str(body.get("reason") or "void")[:64],
                    project_code=cur_code)
    else:  # confirm
        if not row:
            raise Reject(409, "state_conflict", "尚无登记，不能完成")
        if row["state"] == final_state:
            raise Reject(409, "duplicate", "已完成，不能重复完成", {"state": row["state"]})
        if domain == "acceptance":
            concl = str(body.get("conclusion") or "").lower()
            if concl not in ("pass", "fail"):
                raise Reject(400, "param_invalid", "conclusion 须为 pass|fail")
            if concl == "fail":
                raise Reject(422, "business_rejected", "验收结论为 fail，不落完成态", {"conclusion": "fail"})
            vals = dict(state="passed", amount=amount or Decimal(row["amount"] or 0),
                        biz_date=_date(body.get("date")) if body.get("date") else row["biz_date"],
                        doc_no=_doc(body.get("docNo") or row["doc_no"], "docNo"),
                        bank_ref=None, conclusion="pass", project_code=cur_code)
        elif domain == "contract":
            # 签约完成必须确认项目编号：本次带的或已登记的都行，两者皆空则拒
            eff_code = code_in or cur_code
            if not eff_code:
                raise Reject(400, "param_invalid", "签约完成必须确认 projectCode（不得为空）")
            # 账实一致：完成金额与已登记金额不一致即拒
            if amount is not None and row["amount"] and abs(amount - Decimal(row["amount"])) > Decimal("0.01"):
                raise Reject(422, "business_rejected", "完成金额与登记金额不一致",
                             {"registered": row["amount"], "confirmed": str(amount)})
            vals = dict(state="effective", amount=amount or Decimal(row["amount"] or 0),
                        biz_date=_date(body.get("date")) if body.get("date") else row["biz_date"],
                        doc_no=_doc(body.get("docNo") or row["doc_no"], "docNo"), bank_ref=None, conclusion=None,
                        project_code=eff_code)
        else:
            bank = _doc(body.get("bankRef"), "bankRef")
            vals = dict(state="received", amount=amount or Decimal(row["amount"] or 0),
                        biz_date=_date(body.get("date")) if body.get("date") else row["biz_date"],
                        doc_no=_doc(body.get("docNo") or row["doc_no"], "docNo"), bank_ref=bank, conclusion=None,
                        project_code=cur_code)

    ver = int(row["ver"]) + 1 if row else 1
    receipt = "RCPT-%s-%s-%s" % (cfg["system"][:4].upper(), datetime.now().strftime("%Y%m%d%H%M%S"), uuid.uuid4().hex[:6])
    onto = cfg["map"][vals["state"]]
    sql(("REPLACE INTO t_ext_fact (domain, project_id, project_code, state, onto_state, amount, biz_date, doc_no,"
         " bank_ref, conclusion, ver, idem_key, receipt_no) VALUES ("
         f"{q(domain)}, {int(pid)}, {q(vals['project_code'])}, {q(vals['state'])}, {q(onto)}, {q(vals['amount'])}, {q(vals['biz_date'])},"
         f" {q(vals['doc_no'])}, {q(vals['bank_ref'])}, {q(vals['conclusion'])}, {ver}, {q(idem)}, {q(receipt)});"))
    fresh = fetch(domain, pid)
    return 200, _receipt(domain, pid, fresh, replayed=False)


def _receipt(domain, pid, row, replayed):
    cfg = DOMAINS[domain]
    return {
        "receiptId": row["receipt_no"],
        "status": "applied",
        "authoritative": {
            "system": cfg["system"],
            "domain": domain,
            "projectId": int(pid),
            "projectCode": row["project_code"],
            "state": row["state"],
            "ontoState": row["onto_state"],
            "amount": float(row["amount"]) if row["amount"] else None,
            "date": row["biz_date"] or None,
            "docNo": row["doc_no"],
            "bankRef": row["bank_ref"],
            "conclusion": row["conclusion"],
            "version": int(row["ver"]),
        },
        "echo": {"idempotencyKey": row["idem_key"], "replayed": replayed},
        "receivedAt": datetime.now().astimezone().isoformat(timespec="seconds"),
    }


# ---------------- HTTP ----------------

ROUTES = {
    "contract":   [(r"^/contracts/([^/]+)/draft$", "register"), (r"^/contracts/([^/]+)/amend$", "amend"), (r"^/contracts/([^/]+)/confirm$", "confirm"), (r"^/contracts/([^/]+)/void$", "void")],
    "first":      [(r"^/receipts/([^/]+)/expect$", "register"), (r"^/receipts/([^/]+)/amend$", "amend"), (r"^/receipts/([^/]+)/confirm$", "confirm")],
    "acceptance": [(r"^/acceptances/([^/]+)/create$", "register"), (r"^/acceptances/([^/]+)/amend$", "amend"), (r"^/acceptances/([^/]+)/confirm$", "confirm")],
    "final":      [(r"^/receipts/([^/]+)/expect$", "register"), (r"^/receipts/([^/]+)/amend$", "amend"), (r"^/receipts/([^/]+)/confirm$", "confirm")],
}


def make_handler(domain):
    routes = ROUTES[domain]

    class H(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *args):
            pass

        def _send(self, http, payload):
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.send_response(http)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            try:
                m = re.match(r"^/facts/([^/]+)$", self.path)
                if not m:
                    return self._send(404, {"status": "rejected", "code": "not_found"})
                row = fetch(domain, m.group(1))
                if not row:
                    return self._send(404, {"status": "rejected", "code": "not_found", "detail": {"projectId": m.group(1)}})
                return self._send(200, _receipt(domain, m.group(1), row, replayed=True))
            except Exception as e:  # noqa: BLE001
                return self._send(500, {"status": "rejected", "code": "external_fault", "message": str(e)[:200]})

        def do_POST(self):
            body = {}
            try:
                n = int(self.headers.get("Content-Length") or 0)
                if n > 65536:
                    return self._send(413, {"status": "rejected", "code": "too_large"})
                if n:
                    body = json.loads(self.rfile.read(n).decode("utf-8") or "{}")
            except Exception:  # noqa: BLE001
                return self._send(400, {"status": "rejected", "code": "param_invalid", "message": "body 不是合法 JSON"})
            for pat, verb in routes:
                m = re.match(pat, self.path)
                if not m:
                    continue
                try:
                    http, payload = handle(domain, verb, m.group(1), body, self.headers)
                    return self._send(http, payload)
                except Reject as e:
                    return self._send(e.http, {"status": "rejected", "code": e.code,
                                               "message": e.message, "detail": e.detail})
                except json.JSONDecodeError:
                    return self._send(400, {"status": "rejected", "code": "param_invalid", "message": "body 不是合法 JSON"})
                except Exception as e:  # noqa: BLE001
                    return self._send(500, {"status": "rejected", "code": "external_fault", "message": str(e)[:200]})
            return self._send(404, {"status": "rejected", "code": "not_found", "detail": {"path": self.path}})

    return H


def serve():
    servers = []
    for domain, cfg in DOMAINS.items():
        srv = ThreadingHTTPServer(("127.0.0.1", cfg["port"]), make_handler(domain))
        servers.append(srv)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        print(f"[up] {cfg['label']:<12} http://127.0.0.1:{cfg['port']}  ({domain})")
    print("[up] 四服务已启动，Ctrl+C 退出")
    try:
        threading.Event().wait()
    except KeyboardInterrupt:
        for s in servers:
            s.shutdown()
        print("\n[down] 已停止")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--init", action="store_true", help="建 t_ext_fact")
    ap.add_argument("--seed", action="store_true", help="从 t_project 灌初始事实")
    ap.add_argument("--serve", action="store_true", help="起四个服务（默认）")
    a = ap.parse_args()
    if a.init:
        init_table()
    if a.seed:
        seed()
    if a.serve or not (a.init or a.seed):
        serve()


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:  # noqa: BLE001
        print("ERROR:", exc, file=sys.stderr)
        sys.exit(1)
