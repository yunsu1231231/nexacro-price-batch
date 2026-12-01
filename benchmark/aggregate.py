"""Aggregates raw benchmark CSV (measure phase only) into a summary CSV and a Markdown table.

Statistics: mean, median, P95 (nearest-rank: value at ceil(0.95*n)-th position of the sorted sample).
Improvement rate = (baseline - improved) / baseline * 100; not computed when baseline == 0 (SPEC §6).
Only rows of the most recent run_id per scenario are used unless --all-runs is given.

Usage: python aggregate.py raw.csv summary.csv summary.md [--all-runs] [--source server|screen]
"""
import csv
import math
import statistics
import sys
from collections import defaultdict

METRICS = ["http_requests", "records_sent", "body_bytes_client", "body_bytes_server", "total_ms", "server_ms_sum",
           "sql_select", "sql_update", "sql_insert", "db_com_select", "db_com_update", "db_com_commit"]
LABEL = {"A_single": "A 건별", "B_all": "B 전체", "C_changed": "Improved"}


def p95(xs):
    s = sorted(xs)
    return s[max(0, math.ceil(0.95 * len(s)) - 1)]


def rate(base, imp):
    if base == 0:
        return None
    return (base - imp) / base * 100.0


def fnum(v, digits=1):
    if v is None:
        return "n/a"
    if isinstance(v, float) and not v.is_integer():
        return f"{v:,.{digits}f}"
    return f"{int(v):,}"


def timestamp_gaps(rows, limit_s=120):
    """Flags pauses between consecutive iterations of a run (e.g. system standby, TS-05)."""
    import datetime as dt
    by_run = defaultdict(list)
    for r in rows:
        if r.get("timestamp"):
            by_run[r["run_id"]].append(dt.datetime.fromisoformat(r["timestamp"]))
    out = []
    for run, ts in by_run.items():
        ts.sort()
        for a, b in zip(ts, ts[1:]):
            if (b - a).total_seconds() > limit_s:
                out.append(f"run {run}: {int((b - a).total_seconds())} s pause between {a} and {b} — check for standby/interference")
    return out


def main():
    raw, out_csv, out_md = sys.argv[1:4]
    all_runs = "--all-runs" in sys.argv
    source = sys.argv[sys.argv.index("--source") + 1] if "--source" in sys.argv else "server"
    title = {"server": "서버 단독 벤치마크 집계 (Python 하네스, Nexacro 화면 아님)",
             "screen": "Nexacro 화면 측정 집계 (런타임 transaction 기준)"}[source]
    # screen rows only know the body size the server received
    body_key = "body_bytes_client" if source == "server" else "body_bytes_server"
    rows = list(csv.DictReader(open(raw, encoding="utf-8")))
    gap_warnings = timestamp_gaps(rows)
    for w in gap_warnings:
        print("WARNING:", w, file=sys.stderr)
    rows = [r for r in rows if r["phase"] == "measure"]
    if not all_runs:
        latest = {}
        for r in rows:
            latest[r["scenario"]] = max(latest.get(r["scenario"], ""), r["run_id"])
        rows = [r for r in rows if r["run_id"] == latest[r["scenario"]]]

    groups = defaultdict(list)
    for r in rows:
        groups[(r["scenario"], r["strategy"])].append(r)

    summary = []
    for (sc, st), rs in sorted(groups.items()):
        ok = [r for r in rs if r["success"] == "1"]
        s = dict(scenario=sc, strategy=st, loaded_rows=rs[0]["loaded_rows"], modified_rows=rs[0]["modified_rows"],
                 runs=len(rs), success=len(ok), run_ids=";".join(sorted({r["run_id"] for r in rs})))
        for m in METRICS:
            vals = [float(r[m]) for r in ok if r.get(m, "") not in ("", None)]
            if not vals:
                continue
            s[f"{m}_mean"] = statistics.fmean(vals)
            s[f"{m}_median"] = statistics.median(vals)
            s[f"{m}_p95"] = p95(vals)
            s[f"{m}_min"] = min(vals)
            s[f"{m}_max"] = max(vals)
        summary.append(s)

    keys = sorted({k for s in summary for k in s}, key=lambda k: (k not in ("scenario", "strategy"), k))
    with open(out_csv, "w", newline="", encoding="utf-8") as f:
        w = csv.DictWriter(f, fieldnames=keys)
        w.writeheader()
        w.writerows(summary)

    by = {(s["scenario"], s["strategy"]): s for s in summary}
    md = ["# " + title, "",
          f"원본: `{raw}` (measure 단계만, 성공 반복만 통계에 포함). P95 = nearest-rank.", "",
          *([f"> ⚠ {w}" for w in gap_warnings] + [""] if gap_warnings else []),
          "| 시나리오 | 조회/수정 | 전략 | 성공/반복 | HTTP 요청 | 전송 레코드 | 요청 Body(byte) | 저장시간 평균 ms | 중앙값 ms | P95 ms | SELECT | UPDATE | INSERT | DB Com_update | DB Com_commit |",
          "|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for s in summary:
        g = lambda m, kind="mean": s.get(f"{m}_{kind}")
        md.append(f"| {s['scenario']} | {int(s['loaded_rows']):,}/{int(s['modified_rows']):,} | {LABEL.get(s['strategy'], s['strategy'])} "
                  f"| {s['success']}/{s['runs']} | {fnum(g('http_requests'))} | {fnum(g('records_sent'))} | {fnum(g(body_key))} "
                  f"| {fnum(g('total_ms'))} | {fnum(g('total_ms', 'median'))} | {fnum(g('total_ms', 'p95'))} "
                  f"| {fnum(g('sql_select'))} | {fnum(g('sql_update'))} | {fnum(g('sql_insert'))} | {fnum(g('db_com_update'))} | {fnum(g('db_com_commit'))} |")

    md += ["", "## 개선율 (Improved 기준, (기준-개선)/기준×100)", "",
           "| 시나리오 | 비교 기준 | HTTP 요청 | 전송 레코드 | 요청 Body | 저장시간(중앙값) | 저장시간(평균) | UPDATE 수 |",
           "|---|---|---:|---:|---:|---:|---:|---:|"]
    for sc in sorted({s["scenario"] for s in summary}):
        imp = by.get((sc, "C_changed"))
        if not imp:
            continue
        for base_key in ("A_single", "B_all"):
            b = by.get((sc, base_key))
            if not b or "total_ms_mean" not in b or "total_ms_mean" not in imp:
                continue
            cells = []
            for m, kind in (("http_requests", "mean"), ("records_sent", "mean"), (body_key, "mean"),
                            ("total_ms", "median"), ("total_ms", "mean"), ("sql_update", "mean")):
                bv, iv = b.get(f"{m}_{kind}"), imp.get(f"{m}_{kind}")
                r = None if bv is None or iv is None else rate(bv, iv)
                cells.append("n/a" if r is None else f"{r:.1f}%")
            flag = "" if b["success"] == b["runs"] and imp["success"] == imp["runs"] else " ⚠ 실패 반복 있음(성공분만 비교)"
            md.append(f"| {sc} | vs {LABEL[base_key]}{flag} | " + " | ".join(cells) + " |")
    open(out_md, "w", encoding="utf-8").write("\n".join(md) + "\n")
    print("\n".join(md))


if __name__ == "__main__":
    main()
