"""Server-only benchmark of the three save strategies (SPEC §6).

NOT a screen measurement: requests are generated here in the PlatformXML shape a Nexacro transaction sends
(see docs/adr/001 and backend NxRequests). Screen-level numbers come from the Nexacro form's measurement grid.

Per iteration:
  1. restore DB to the seed state (excluded from timing)
  2. search the N rows like the screen does (excluded)
  3. apply the deterministic edits: K targets at rows i*(N//K), new price = loaded price + 10
  4. TIMED: first save request start -> last response fully read
  5. verify the DB (excluded): exactly the K target rows changed, to the expected prices

Usage: python bench.py --base http://127.0.0.1:8080 --out results/raw-results-server.csv [--warmup 5 --runs 30]
"""
import argparse
import csv
import datetime as dt
import http.client
import os
import platform
import random
import subprocess
import sys
import time
import urllib.parse
import uuid
import xml.etree.ElementTree as ET
from xml.sax.saxutils import escape

NS = "http://www.nexacroplatform.com/platform/dataset"
SCENARIOS = {  # id: (loaded rows N, modified rows K)
    "S1": (100, 10), "S2": (1000, 10), "S3": (1000, 100),
    "S4": (10000, 100), "S5": (10000, 1000), "S6": (1000, 1000),
}
STRATEGIES = ("A_single", "B_all", "C_changed")
ENDPOINT = {"A_single": "/api/products/save/single", "B_all": "/api/products/save/all",
            "C_changed": "/api/products/save/changed"}
COLUMNS = [("productId", "STRING", 20), ("productName", "STRING", 100), ("category", "STRING", 30),
           ("orgPrice", "BIGDECIMAL", 16), ("price", "BIGDECIMAL", 16), ("version", "INT", 10)]
COL_IDS = [c[0] for c in COLUMNS]


# ----------------------------------------------------------------------------- PlatformXML

def _cols(values):
    return "".join(f'<Col id="{c}">{escape(values[c])}</Col>' for c in COL_IDS if values.get(c) is not None)


def build_xml(params, rows):
    """rows: list of (rowType, values, orgValues|None) -> PlatformXML bytes (compact, UTF-8)."""
    out = ['<?xml version="1.0" encoding="UTF-8"?>', f'<Root xmlns="{NS}" ver="4000"><Parameters>']
    for k, v in params.items():
        out.append(f'<Parameter id="{k}">{escape(str(v))}</Parameter>')
    out.append('</Parameters>')
    if rows is not None:
        out.append('<Dataset id="input"><ColumnInfo>')
        out.extend(f'<Column id="{i}" type="{t}" size="{s}"/>' for i, t, s in COLUMNS)
        out.append('</ColumnInfo><Rows>')
        for rtype, values, org in rows:
            out.append('<Row>' if rtype == "normal" else f'<Row type="{rtype}">')
            out.append(_cols(values))
            if org is not None:
                out.append('<OrgRow>' + _cols(org) + '</OrgRow>')
            out.append('</Row>')
        out.append('</Rows></Dataset>')
    out.append('</Root>')
    return "".join(out).encode("utf-8")


def parse_xml(body):
    root = ET.fromstring(body)
    params = {p.get("id"): (p.text or "") for p in root.iter(f"{{{NS}}}Parameter")}
    datasets = {}
    for ds in root.iter(f"{{{NS}}}Dataset"):
        rows = []
        for r in ds.iter(f"{{{NS}}}Row"):
            rows.append({c.get("id"): (c.text or "") for c in r.findall(f"{{{NS}}}Col")})
        datasets[ds.get("id")] = rows
    return params, datasets


# ----------------------------------------------------------------------------- HTTP / DB

class Client:
    def __init__(self, base):
        u = urllib.parse.urlparse(base)
        self.host, self.port = u.hostname, u.port or 80
        self.conn = http.client.HTTPConnection(self.host, self.port, timeout=120)

    def post(self, path, body):
        """Returns (status, response bytes). Keep-alive connection, like a browser runtime."""
        try:
            self.conn.request("POST", path, body=body, headers={"Content-Type": "text/xml; charset=UTF-8"})
            r = self.conn.getresponse()
            return r.status, r.read()
        except (http.client.HTTPException, ConnectionError):
            self.conn.close()
            self.conn = http.client.HTTPConnection(self.host, self.port, timeout=120)
            raise

    def call(self, path, params, rows=None):
        status, body = self.post(path, build_xml(params, rows))
        if status != 200:
            raise RuntimeError(f"{path} HTTP {status}")
        return parse_xml(body)


class MySqlStatus:
    """Global Com_* counters of the dedicated benchmark instance (no other clients) for cross-checking."""

    def __init__(self, mysql_exe, port):
        self.cmd = [mysql_exe, "-h127.0.0.1", f"-P{port}", "-uroot", "-N", "-B", "-e",
                    "SHOW GLOBAL STATUS WHERE Variable_name IN ('Com_select','Com_update','Com_insert','Com_commit','Com_rollback')"]
        self.enabled = os.path.exists(mysql_exe)

    def snapshot(self):
        if not self.enabled:
            return {}
        out = subprocess.run(self.cmd, capture_output=True, text=True, check=True).stdout
        return {line.split("\t")[0]: int(line.split("\t")[1]) for line in out.strip().splitlines()}


# ----------------------------------------------------------------------------- experiment

def targets(n, k):
    step = n // k
    return [i * step for i in range(k)]


def run_save(client, strategy, loaded, target_idx, tag):
    """Executes one complete save with the given strategy. Returns metrics dict (timed part only)."""
    edited = {i: dict(loaded[i], price=str(int(loaded[i]["price"]) + 10)) for i in target_idx}
    m = dict(http_requests=0, records_sent=0, body_bytes_client=0, body_bytes_server=0,
             sql_select=0, sql_update=0, sql_insert=0, server_micros=0, updated=0, ok=True, error="")
    reqs = []
    if strategy == "A_single":
        # the screen copies each edited row into a 1-row dataset and applyChange()s it -> NORMAL row
        for seq, i in enumerate(target_idx):
            reqs.append(({"requestId": f"{tag}-{seq}", "seq": seq}, [("normal", edited[i], None)]))
    elif strategy == "B_all":
        rows = [("update", edited[i], loaded[i]) if i in edited else ("normal", loaded[i], None)
                for i in range(len(loaded))]
        reqs.append(({"requestId": tag}, rows))
    else:
        reqs.append(({"requestId": tag}, [("update", edited[i], loaded[i]) for i in target_idx]))
    bodies = [build_xml(p, r) for p, r in reqs]  # serialization happens before the clock, as in the runtime

    t0 = time.perf_counter()
    for body in bodies:
        try:
            status, resp = client.post(ENDPOINT[strategy], body)
        except (OSError, http.client.HTTPException) as e:  # record as a failed iteration instead of aborting the run
            m["http_requests"] += 1
            m["ok"], m["error"] = False, f"connection error: {type(e).__name__}"
            break
        m["http_requests"] += 1
        m["body_bytes_client"] += len(body)
        params, _ = parse_xml(resp) if status == 200 else ({}, {})
        if status != 200 or int(params.get("ErrorCode", "-1")) < 0:
            m["ok"], m["error"] = False, f"HTTP {status} {params.get('ErrorMsg', '')[:80]}"
            break  # Baseline A stops at the first failure
        for k_csv, k_param in (("body_bytes_server", "requestBytes"), ("sql_select", "sqlSelect"),
                               ("sql_update", "sqlUpdate"), ("sql_insert", "sqlInsert"),
                               ("server_micros", "serverMicros"), ("updated", "updated")):
            m[k_csv] += int(params.get(k_param, 0))
    m["total_ms"] = (time.perf_counter() - t0) * 1000.0
    m["records_sent"] = sum(len(r) for _, r in reqs[:m["http_requests"]])
    return m, edited


def verify_db(client, n, edited):
    _, ds = client.call("/api/products/search", {})
    rows = ds["ds_product"]
    assert len(rows) == n, f"expected {n} rows, got {len(rows)}"
    wrong = 0
    for i, r in enumerate(rows):
        expected = edited[i]["price"] if i in edited else None
        if expected is not None and r["price"] != expected:
            wrong += 1
        if expected is None and r["version"] != "0":
            wrong += 1  # a non-target row was touched
    return wrong


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", default="http://127.0.0.1:8080")
    ap.add_argument("--out", default="results/raw-results-server.csv")
    ap.add_argument("--warmup", type=int, default=5)
    ap.add_argument("--runs", type=int, default=30)
    ap.add_argument("--scenarios", default=",".join(SCENARIOS))
    ap.add_argument("--seed", type=int, default=20261130)
    ap.add_argument("--mysql", default=r"C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe")
    ap.add_argument("--mysql-port", default="3307")
    a = ap.parse_args()

    rnd = random.Random(a.seed)
    client = Client(a.base)
    status = MySqlStatus(a.mysql, a.mysql_port)
    os.makedirs(os.path.dirname(a.out) or ".", exist_ok=True)
    fields = ["run_id", "timestamp", "scenario", "loaded_rows", "modified_rows", "strategy", "phase", "iteration",
              "order_in_round", "success", "error", "db_mismatches", "http_requests", "records_sent",
              "body_bytes_client", "body_bytes_server", "total_ms", "server_ms_sum", "sql_select", "sql_update",
              "sql_insert", "db_com_select", "db_com_update", "db_com_insert", "db_com_commit", "db_com_rollback",
              "updated_rows"]
    run_id = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    new_file = not os.path.exists(a.out)
    with open(a.out, "a", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=fields)
        if new_file:
            w.writeheader()
        for sc in a.scenarios.split(","):
            n, k = SCENARIOS[sc]
            client.call("/api/dev/reset", {"n": n})
            tidx = targets(n, k)
            total_rounds = a.warmup + a.runs
            for rnd_i in range(total_rounds):
                order = list(STRATEGIES)
                rnd.shuffle(order)  # randomized order inside each round to spread order effects
                for pos, strategy in enumerate(order):
                    client.call("/api/dev/restore", {})
                    _, ds = client.call("/api/products/search", {})
                    loaded = ds["ds_product"]
                    tag = f"{run_id}-{sc}-{strategy}-{rnd_i}-{uuid.uuid4().hex[:6]}"
                    before = status.snapshot()
                    m, edited = run_save(client, strategy, loaded, tidx, tag)
                    after = status.snapshot()
                    mismatches = verify_db(client, n, edited) if m["ok"] else -1
                    phase = "warmup" if rnd_i < a.warmup else "measure"
                    d = {k2: after.get(k2, 0) - before.get(k2, 0) for k2 in after}
                    w.writerow(dict(
                        run_id=run_id, timestamp=dt.datetime.now().isoformat(timespec="seconds"),
                        scenario=sc, loaded_rows=n, modified_rows=k, strategy=strategy, phase=phase,
                        iteration=rnd_i - a.warmup + 1 if phase == "measure" else rnd_i + 1,
                        order_in_round=pos, success=int(m["ok"] and mismatches == 0), error=m["error"],
                        db_mismatches=mismatches, http_requests=m["http_requests"], records_sent=m["records_sent"],
                        body_bytes_client=m["body_bytes_client"], body_bytes_server=m["body_bytes_server"],
                        total_ms=f"{m['total_ms']:.3f}", server_ms_sum=f"{m['server_micros'] / 1000:.3f}",
                        sql_select=m["sql_select"], sql_update=m["sql_update"], sql_insert=m["sql_insert"],
                        db_com_select=d.get("Com_select", ""), db_com_update=d.get("Com_update", ""),
                        db_com_insert=d.get("Com_insert", ""), db_com_commit=d.get("Com_commit", ""),
                        db_com_rollback=d.get("Com_rollback", ""), updated_rows=m["updated"]))
                    f.flush()
                print(f"{sc} round {rnd_i + 1}/{total_rounds} done", flush=True)

    env_path = os.path.join(os.path.dirname(a.out) or ".", f"environment-{run_id}.txt")
    with open(env_path, "w", encoding="utf-8") as ef:
        ef.write(f"run_id={run_id}\nplatform={platform.platform()}\nprocessor={platform.processor()}\n"
                 f"cpu_count={os.cpu_count()}\npython={sys.version.split()[0]}\nbase={a.base}\n"
                 f"warmup={a.warmup}\nruns={a.runs}\nseed={a.seed}\nscenarios={a.scenarios}\n"
                 f"command={' '.join(sys.argv)}\n")
    print("done", run_id)


if __name__ == "__main__":
    main()
