"""The error budget gate of the pipeline (Day 14): enforces the budget policy of configs/observability/sla.yaml before a
change reaches production. Usage:

    python samples/delivery/budget_gate.py --prometheus http://prometheus:9090 [--change feature|fix|rollback] [--approved-by NAME]

Exit codes: 0 release as usual, 3 canary only (50% to 100% used), 4 frozen (above 100%), 2 budget unknown.
Rollbacks always pass. A fix during a freeze passes only with a named approver (written to the job log, which is kept).
An unknown budget stops the release: the gate fails closed, as ingestion does.
"""
import argparse
import json
import os
import sys
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "security"))
from security_lib import load  # noqa: E402

NORMAL, UNKNOWN, CANARY_ONLY, FROZEN = 0, 2, 3, 4


def query_text(root="."):
    gate = load(f"{root}/configs/delivery/pipeline.yaml")["budget_gate"]
    objective = next(o for o in load(f"{root}/configs/observability/sla.yaml")["objectives"] if o["id"] == gate["objective_from"])
    return gate["query"].replace("{objective}", str(objective["sli"]["good_share"])), gate


def budget_used(prometheus, query, timeout=10):
    """Share of the budget used, or None when Prometheus cannot say."""
    url = f"{prometheus.rstrip('/')}/api/v1/query?" + urllib.parse.urlencode({"query": query})
    try:
        with urllib.request.urlopen(url, timeout=timeout) as r:
            body = json.load(r)
    except (OSError, ValueError):
        return None
    result = body.get("data", {}).get("result", []) if body.get("status") == "success" else []
    if len(result) != 1:
        return None
    value = float(result[0]["value"][1])
    return None if value != value else value  # NaN: no traffic in the window


def decide(used, gate, change="feature", approved_by=None):
    if change == "rollback":
        return NORMAL, "rollback: always allowed"
    if used is None:
        return UNKNOWN, "budget unknown: no release until Prometheus answers"
    share = f"{used:.0%} of the 30-day budget used"
    if used > gate["stop_above"]:
        if change == "fix" and approved_by:
            return NORMAL, f"{share}: frozen, fix approved by {approved_by}"
        return FROZEN, f"{share}: frozen, only rollbacks and approved fixes"
    if used > gate["warn_above"]:
        return CANARY_ONLY, f"{share}: canary only, at most one change a day"
    return NORMAL, f"{share}: release as usual"


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--prometheus", required=True)
    p.add_argument("--change", choices=["feature", "fix", "rollback"], default="feature")
    p.add_argument("--approved-by")
    a = p.parse_args()
    query, gate = query_text()
    code, text = decide(budget_used(a.prometheus, query), gate, a.change, a.approved_by)
    print(text)
    sys.exit(code)


if __name__ == "__main__":
    main()
