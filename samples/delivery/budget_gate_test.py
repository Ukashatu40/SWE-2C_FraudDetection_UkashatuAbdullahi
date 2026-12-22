"""Tests the error budget gate against a small stand-in for the Prometheus API (Day 14). Usage: python samples/delivery/budget_gate_test.py"""
import http.server
import json
import os
import subprocess
import sys
import threading

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from budget_gate import CANARY_ONLY, FROZEN, NORMAL, UNKNOWN, budget_used, decide, query_text  # noqa: E402

ANSWER = {}


class Prometheus(http.server.BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802 - the name http.server wants
        ANSWER["asked"] = self.path
        body = json.dumps(ANSWER["body"]).encode()
        self.send_response(ANSWER.get("status", 200))
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


def vector(value):
    return {"status": "success", "data": {"resultType": "vector", "result": [{"metric": {}, "value": [0, value]}]}}


def main():
    server = http.server.HTTPServer(("127.0.0.1", 0), Prometheus)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    url = f"http://127.0.0.1:{server.server_port}"
    query, gate = query_text()
    errors = []

    def expect(name, got, want):
        if got != want:
            errors.append(f"{name}: got {got}, want {want}")

    if "0.9999" not in query or "{objective}" in query:
        errors.append(f"the objective of sla.yaml is not in the query: {query}")
    cases = [("0.2", "feature", None, NORMAL), ("0.7", "feature", None, CANARY_ONLY), ("1.3", "feature", None, FROZEN), ("1.3", "fix", None, FROZEN),
             ("1.3", "fix", "incident lead", NORMAL), ("1.3", "rollback", None, NORMAL), ("NaN", "feature", None, UNKNOWN)]
    for value, change, approver, want in cases:
        ANSWER["body"] = vector(value)
        expect(f"{value} {change} {approver}", decide(budget_used(url, query), gate, change, approver)[0], want)
    if "avg_over_time" not in ANSWER.get("asked", ""):
        errors.append("the gate did not send the query of pipeline.yaml")
    ANSWER["body"] = {"status": "success", "data": {"resultType": "vector", "result": []}}
    expect("no series", decide(budget_used(url, query), gate)[0], UNKNOWN)
    ANSWER["body"], ANSWER["status"] = {"status": "error"}, 500
    expect("Prometheus fails", decide(budget_used(url, query), gate)[0], UNKNOWN)
    server.shutdown()
    server.server_close()
    expect("Prometheus is gone", decide(budget_used(url, query, timeout=2), gate)[0], UNKNOWN)
    expect("rollback without Prometheus", decide(None, gate, "rollback")[0], NORMAL)
    # the command line gives the same answer as an exit code
    code = subprocess.run([sys.executable, "samples/delivery/budget_gate.py", "--prometheus", url], capture_output=True).returncode
    expect("exit code without Prometheus", code, UNKNOWN)
    if errors:
        sys.exit("\n".join(errors))
    print(f"budget gate OK: {len(cases) + 5} cases")


if __name__ == "__main__":
    main()
