"""Once a month, writes down every score and price from funds.json, so the scores can later be checked against what
really happened. Usage: python scripts/track.py funds.json scores.csv

Rows are only ever added. RULES changes whenever the scoring formula does, so different formulas are never mixed up.
"""
import csv
import json
import os
import sys
from datetime import datetime, timezone

RULES = "2026-12-28b"
HEAD = ["date", "rules", "kind", "symbol", "price", "value_score", "quality_score", "total_score"]


def rows(scan):
    day = datetime.fromtimestamp(scan["at"] / 1000, timezone.utc).strftime("%Y-%m-%d")
    f = lambda x, n: "" if x is None else round(x, n)
    line = lambda kind, r: [day, RULES, kind, r["sym"], f(r["price"], 4), f(r.get("val"), 1), f(r.get("fund"), 1), f(r.get("score"), 1)]
    out, seen = [], set()
    for r in sorted(scan["rows"], key=lambda r: r["sym"]):
        if r.get("price") is not None:
            out.append(line("fund", r))
        for h in r["holdings"]:
            if h["sym"] not in seen and h.get("price") is not None:
                seen.add(h["sym"])
                out.append(line("stock", h))
    return day, out


def main(scan_path, csv_path):
    with open(scan_path, encoding="utf-8") as f:
        day, new = rows(json.load(f))
    old = []
    if os.path.exists(csv_path):
        with open(csv_path, encoding="utf-8", newline="") as f:
            old = list(csv.DictReader(f))
    if any(r["date"][:7] == day[:7] and r["rules"] == RULES for r in old):
        print(f"{day[:7]} already recorded")
        return
    with open(csv_path, "a", encoding="utf-8", newline="") as f:
        w = csv.writer(f)
        if not old:
            w.writerow(HEAD)
        w.writerows(new)
    print(f"recorded {len(new)} scores for {day}")


if __name__ == "__main__":
    main(*sys.argv[1:3])
