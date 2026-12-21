"""Runs every alert against test data with promtool, and every route with amtool (Day 12). Needs Docker. About 90 seconds.

Each alert has to fire in its bad cases and to stay silent in its good ones. Then every limit that a query compares with is
moved by 40% down and 60% up: the tests have to notice. Limits that they do not notice are listed, and they fail the run when
the limit comes from the brief or from the fallbacks.
Usage (repository root): python samples/monitoring/rules_test.py
"""
import copy
import os
import pathlib
import re
import subprocess
import sys
import tempfile

from check_monitoring import BRIEF, promised
from monitoring_lib import Monitoring, render, rule_tests

PROMETHEUS, ALERTMANAGER = "prom/prometheus:v3.13.7", "prom/alertmanager:v0.35.1"
LIMIT = re.compile(r"(?<![\w=!])(>=|<=|>|<) (\d[\d.]*)")
# labels of an alert -> receivers in the order of the file
ROUTES = [({"severity": "P1", "team": "operations"}, "page-operations"), ({"severity": "P1", "team": "security"}, "page-security"), ({"severity": "P2", "team": "operations"}, "slack-alerts,follow-up-operations"),
          ({"severity": "P2", "team": "security", "notify": "gateway-guard"}, "gateway-guard,slack-alerts,follow-up-security"), ({"severity": "P3", "team": "operations"}, "daily-digest"), ({"severity": "P4", "team": "operations"}, "weekly-review"),
          ({"severity": "none", "notify": "heartbeat"}, "heartbeat"), ({"severity": "typing-error"}, "slack-alerts")]


def docker(image, folder, script):
    return subprocess.run(["docker", "run", "--rm", "--entrypoint", "sh", "-v", f"{folder}:/t:ro", "-w", "/t", image, "-c", script], capture_output=True, text=True)


def mutants(m):
    """(file name without end, alert, which limit, files)"""
    for a in m.alerts:
        for i, limit in enumerate(LIMIT.finditer(a["expr"])):
            if not float(limit[2]):
                continue
            for factor in (0.6, 1.6):
                changed = copy.copy(m)
                changed.alerts = [{**a, "expr": a["expr"][:limit.start(2)] + f"{float(limit[2]) * factor:g}" + a["expr"][limit.end(2):]}]
                name = f"{a['name']}-{i}-{factor}"
                yield name, a["name"], f"{limit[0]} moved to {float(limit[2]) * factor:g}", {k.replace(a["name"], name): t.replace(f"{a['name']}.rules.yml", f"{name}.rules.yml") for k, t in rule_tests(changed).items()}


def main():
    m, errors = Monitoring(), []
    with tempfile.TemporaryDirectory(dir=os.environ.get("TMPDIR")) as tmp:
        tmp = pathlib.Path(tmp).resolve()
        for folder in ("files", "tests", "mutants"):
            (tmp / folder).mkdir()
        for path, text in render(m).items():
            if path.startswith("configs/prometheus/"):
                (tmp / "files" / pathlib.Path(path).name).write_text(text)
        tests = rule_tests(m)
        for name, text in tests.items():
            (tmp / "tests" / name).write_text(text)
        moved = {}
        for name, alert, what, files in mutants(m):
            moved[name] = (alert, what)
            for f, text in files.items():
                (tmp / "mutants" / f).write_text(text)
        subprocess.run(["chmod", "-R", "a+rX", str(tmp)], check=True)

        each = "ls *.test.yml | xargs -P 10 -n 1 sh -c 'if out=$(promtool test rules \"$0\" 2>&1); then echo \"PASS $0\"; else echo \"FAIL $0 $(echo $out)\"; fi'"
        r = docker(PROMETHEUS, tmp, f"cd files && promtool check rules recording.yml alerts.yml alerts-planned.yml >&2 && CELL=x POD_NAME=y promtool check config --syntax-only prometheus.yml >&2 || exit 1; cd ../tests; {each}; cd ../mutants; {each}")
        if r.returncode:
            sys.exit(r.stdout + r.stderr)
        done = dict((line.split()[1].removesuffix(".test.yml"), line) for line in r.stdout.splitlines())
        for a in m.alerts:
            if not done.get(a["name"], "").startswith("PASS"):
                errors.append(done.get(a["name"], f"{a['name']} was not tested"))
        unnoticed = [(alert, what) for name, (alert, what) in moved.items() if not done.get(name, "").startswith("FAIL")]
        strict = {b[0] for b in BRIEF} | {p[0] for p in promised() if p[3].endswith("fallbacks.yaml")}
        errors += [f"{alert}: the tests do not notice '{what}'" for alert, what in unnoticed if alert in strict]

        script = "amtool check-config alertmanager.yml >&2 || exit 1\n" + "\n".join("amtool config routes test --config.file=alertmanager.yml " + " ".join(f"{k}={v}" for k, v in labels.items()) for labels, _ in ROUTES)
        r = docker(ALERTMANAGER, tmp / "files", script)
        if r.returncode:
            sys.exit(r.stdout + r.stderr)
        for (labels, expected), got in zip(ROUTES, r.stdout.split()):
            if got != expected:
                errors.append(f"routing: {labels} goes to {got} and not to {expected}")
    if errors:
        sys.exit("\n".join(errors))
    cases = sum(t.count("promql_expr_test:") for t in tests.values())
    if "-v" in sys.argv:
        print("\n".join(f"not noticed: {a}: {w}" for a, w in unnoticed))
    print(f"alerts OK: {len(m.alerts)} alerts in {cases} cases, {len(ROUTES)} routes; {len(moved) - len(unnoticed)} of {len(moved)} moved limits noticed, all of them for limits of the brief and the fallbacks")


if __name__ == "__main__":
    main()
