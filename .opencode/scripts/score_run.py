#!/usr/bin/env python3
"""Score a pytest JUnit XML run and append a row to runs.jsonl.

Standard library only (Android/Termux friendly). Device-only counters are
set to null until on-device JSONL logs exist -- never fabricate zeros.
"""
import json
import os
import subprocess
import xml.etree.ElementTree as ET
from datetime import datetime, timezone

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
EVALS = os.path.join(ROOT, ".opencode", "evals")
JUNIT = os.path.join(EVALS, "latest_junit.xml")
RUNS = os.path.join(EVALS, "runs.jsonl")


def main():
    commit = _git_commit()
    ts = datetime.now(timezone.utc).isoformat()

    tree = ET.parse(JUNIT)
    suites = tree.getroot()
    # <testsuite> carries the aggregate counts; <testsuites> root does not.
    suite = suites.find("testsuite")
    total = int(suite.get("tests", 0)) if suite is not None else 0
    failures = int(suite.get("failures", 0)) if suite is not None else 0
    errors = int(suite.get("errors", 0)) if suite is not None else 0
    skipped = int(suite.get("skipped", 0)) if suite is not None else 0
    passed = total - failures - errors - skipped

    first_attempt_success = passed / total if total else None
    row = {
        "commit": commit,
        "timestamp": ts,
        "total_cases": total,
        "passed": passed,
        "failed": failures + errors,
        "first_attempt_success": first_attempt_success,
        "stale_abort_count": None,
        "no_op_repeat_count": None,
        "deadline_miss_count": None,
        "precheck_ms": None,
        "verify_ms": None,
    }

    os.makedirs(EVALS, exist_ok=True)
    with open(RUNS, "a", encoding="utf-8") as f:
        f.write(json.dumps(row, separators=(",", ":")) + "\n")

    print(json.dumps(row, separators=(",", ":")))
    print("tests=%d passed=%d failed=%d skipped=%d" % (total, passed, failures + errors, skipped))


def _git_commit():
    try:
        out = subprocess.check_output(
            ["git", "rev-parse", "HEAD"], cwd=ROOT, stderr=subprocess.DEVNULL
        )
        return out.decode().strip()
    except Exception:
        return None


if __name__ == "__main__":
    main()
