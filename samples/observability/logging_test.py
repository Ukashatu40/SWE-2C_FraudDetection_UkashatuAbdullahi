"""Runs the second masking layer and the generated configuration in the pinned Fluent Bit image (Day 13).

1. Every mask_test of configs/observability/logging.yaml goes through configs/logging/mask.lua inside Fluent Bit, in a
   field at the top and in a nested field; the time of the line must become the time of the record.
2. configs/logging/fluent-bit.yaml must load (--dry-run).
Needs Docker. Run from the repository root.
"""
import json
import os
import subprocess
import sys
import tempfile

from observability_lib import Observability

IMAGE = "fluent/fluent-bit:5.2.2"
AT = "2026-12-21T10:42:07.311Z"
TEST_CONFIG = """service: {flush: 1, log_level: warn}
parsers:
  - {name: json, format: json}
pipeline:
  inputs:
    - {name: tail, tag: t, path: /in/lines.log, read_from_head: true, exit_on_eof: true, parser: json}
  filters:
    - {name: lua, match: '*', script: /scripts/mask.lua, call: mask_record}
  outputs:
    - {name: stdout, match: '*', format: json_lines, json_date_key: date, json_date_format: iso8601}
"""


def docker(*args):
    return subprocess.run(["docker", "run", "--rm", *args], capture_output=True, text=True, timeout=120)


def main():
    o = Observability()
    tests = o.logging["mask_tests"]
    scripts = os.path.abspath("configs/logging")
    errors = []
    with tempfile.TemporaryDirectory() as tmp:
        with open(f"{tmp}/lines.log", "w") as f:
            for i, t in enumerate(tests):
                f.write(json.dumps({"@timestamp": AT, "n": i, "message": t["in"], "kubernetes": {"labels": {"x": t["in"]}}}) + "\n")
        with open(f"{tmp}/test.yaml", "w") as f:
            f.write(TEST_CONFIG)
        run = docker("-v", f"{tmp}:/in:ro", "-v", f"{scripts}:/scripts:ro", IMAGE, "-c", "/in/test.yaml")
        records = [json.loads(line) for line in run.stdout.splitlines() if line.startswith("{")]
    if len(records) != len(tests):
        sys.exit(f"Fluent Bit gave {len(records)} records for {len(tests)} lines:\n{run.stdout[-2000:]}\n{run.stderr[-2000:]}")
    for r in sorted(records, key=lambda r: r["n"]):
        t = tests[r["n"]]
        for where, value in (("top", r["message"]), ("nested", r["kubernetes"]["labels"]["x"])):
            if value != t["out"]:
                errors.append(f"{where}: {t['in']!r} became {value!r}, expected {t['out']!r}")
        if "@timestamp" in r or not r["date"].startswith(AT[:19]):
            errors.append(f"the time of the line is not the time of the record: {r}")

    env = {"ELASTICSEARCH_HOST": "es", "ELASTICSEARCH_USER": "u", "ELASTICSEARCH_PASSWORD": "p", "CELL": "in"}
    dry = docker(*[x for k, v in env.items() for x in ("-e", f"{k}={v}")], "-v", f"{os.path.abspath('configs/logging')}:/cfg:ro",
                 "-v", f"{scripts}/mask.lua:/fluent-bit/scripts/mask.lua:ro", IMAGE, "-c", "/cfg/fluent-bit.yaml", "--dry-run")
    if dry.returncode != 0 or "configuration test is successful" not in dry.stdout + dry.stderr:
        errors.append(f"fluent-bit.yaml does not load:\n{(dry.stdout + dry.stderr)[-2000:]}")
    if errors:
        sys.exit("\n".join(errors))
    print(f"logging OK: {len(tests)} mask tests in Fluent Bit ({IMAGE}), at the top and nested; time of the line kept; fluent-bit.yaml loads")


if __name__ == "__main__":
    main()
