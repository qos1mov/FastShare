"""Fail when backend line or branch coverage drops below the production thresholds.

Usage: python scripts/ci/coverage_gate.py coverage.json [min_line] [min_branch]
"""

from __future__ import annotations

import json
import sys


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print("usage: coverage_gate.py coverage.json [min_line] [min_branch]")
        return 2
    min_line = float(argv[2]) if len(argv) > 2 else 90.0
    min_branch = float(argv[3]) if len(argv) > 3 else 85.0
    with open(argv[1], encoding="utf-8") as fh:
        totals = json.load(fh)["totals"]
    line = 100.0 * totals["covered_lines"] / max(1, totals["num_statements"])
    branch = 100.0 * totals["covered_branches"] / max(1, totals["num_branches"])
    print(f"coverage: line {line:.1f}% (min {min_line:.0f}%), branch {branch:.1f}% (min {min_branch:.0f}%)")
    ok = line >= min_line and branch >= min_branch
    if not ok:
        print("coverage gate FAILED")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
