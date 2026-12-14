#!/usr/bin/env python3
"""Turn JMeter .jtl files into the Lab 05 results table and charts.

Expected file names (in --dir):

    before-1.jtl   before-50.jtl   before-200.jtl   before-500.jtl
    after-1.jtl    after-50.jtl    after-200.jtl    after-500.jtl

Run headless JMeter like this:

    jmeter -n -t documents/software-architecture/labs/Lab5/tests/performance/lb-flow.jmx \
      -Jthreads=50 -Jramp=10 -Jduration=60 \
      -Jhost=$(minikube ip) -Jport=30080 \
      -l documents/software-architecture/labs/Lab5/evidence/raw/before-50.jtl

Then:

    python3 scripts/plot-results.py
"""
from __future__ import annotations

import argparse
import csv
import statistics
import sys
from pathlib import Path


def percentile(values: list[float], pct: float) -> float:
    if not values:
        return 0.0
    ordered = sorted(values)
    index = max(0, min(len(ordered) - 1, int(round((pct / 100.0) * (len(ordered) - 1)))))
    return ordered[index]


def read_jtl(path: Path) -> dict[str, float | int]:
    elapsed: list[float] = []
    timestamps: list[float] = []
    errors = 0
    with path.open(newline="", encoding="utf-8", errors="replace") as handle:
        reader = csv.DictReader(handle)
        for row in reader:
            try:
                elapsed.append(float(row.get("elapsed") or 0))
                timestamps.append(float(row.get("timeStamp") or 0))
            except ValueError:
                continue
            if str(row.get("success", "true")).lower() != "true":
                errors += 1
    count = len(elapsed)
    if count == 0 or not timestamps:
        return {"samples": 0, "avg_ms": 0.0, "p95_ms": 0.0, "throughput_rps": 0.0, "error_pct": 0.0}
    duration_s = max(1e-9, (max(timestamps) - min(timestamps)) / 1000.0)
    return {
        "samples": count,
        "avg_ms": statistics.fmean(elapsed),
        "p95_ms": percentile(elapsed, 95),
        "throughput_rps": count / duration_s,
        "error_pct": (errors / count) * 100.0,
    }


def parse_name(path: Path) -> tuple[str, int] | None:
    stem = path.stem
    if "-" not in stem:
        return None
    phase, threads = stem.rsplit("-", 1)
    try:
        return phase, int(threads)
    except ValueError:
        return None


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", default="documents/software-architecture/labs/Lab5/evidence/raw")
    parser.add_argument("--out", default="documents/software-architecture/labs/Lab5/charts")
    args = parser.parse_args()

    raw_dir = Path(args.dir)
    out_dir = Path(args.out)
    out_dir.mkdir(parents=True, exist_ok=True)

    rows: list[dict[str, object]] = []
    for path in sorted(raw_dir.glob("*.jtl")):
        parsed = parse_name(path)
        if not parsed:
            continue
        phase, threads = parsed
        metrics = read_jtl(path)
        rows.append({"phase": phase, "threads": threads, **metrics})

    if not rows:
        print(f"no .jtl files found in {raw_dir}", file=sys.stderr)
        return 1

    rows.sort(key=lambda row: (str(row["phase"]), int(row["threads"])))

    summary = Path(args.out) / "summary.csv"
    with summary.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(
            handle,
            fieldnames=["phase", "threads", "samples", "avg_ms", "p95_ms", "throughput_rps", "error_pct"],
        )
        writer.writeheader()
        writer.writerows(rows)
    print(f"wrote {summary}")

    try:
        import matplotlib

        matplotlib.use("Agg")
        import matplotlib.pyplot as plt
    except ImportError:
        print("matplotlib not installed; CSV only (pip install matplotlib)", file=sys.stderr)
        return 0

    for metric, label, filename in (
        ("p95_ms", "p95 latency (ms)", "latency-vs-users.png"),
        ("throughput_rps", "Throughput (req/s)", "throughput-vs-users.png"),
    ):
        plt.figure(figsize=(8, 5))
        for phase in sorted({str(row["phase"]) for row in rows}):
            points = [row for row in rows if str(row["phase"]) == phase]
            xs = [int(row["threads"]) for row in points]
            ys = [float(row[metric]) for row in points]
            plt.plot(xs, ys, marker="o", label=phase)
        plt.xlabel("Active users (threads)")
        plt.ylabel(label)
        plt.title(label.replace(" (ms)", "").replace(" (req/s)", "") + " vs active users")
        plt.grid(True, alpha=0.3)
        plt.legend()
        target = out_dir / filename
        plt.tight_layout()
        plt.savefig(target, dpi=150)
        plt.close()
        print(f"wrote {target}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
