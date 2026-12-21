"""Writes configs/prometheus, configs/grafana and docs/12-observability from configs/monitoring (Day 12).

With --check nothing is written: the command fails when a file differs from its sources or is left over.
"""
import glob
import sys

from monitoring_lib import Monitoring, render

files = render(Monitoring())
keep = set(files) | {"docs/12-observability/runbooks/TEMPLATE.md", "docs/12-observability/runbooks/card-key-leaked.md"}
left = [p for pattern in ("configs/prometheus/*", "configs/grafana/*", "docs/12-observability/runbooks/*") for p in glob.glob(pattern) if p not in keep]
if "--check" in sys.argv:
    def differs(path, text):
        try:
            return open(path, encoding="utf-8").read() != text
        except FileNotFoundError:
            return True
    wrong = [p for p, t in files.items() if differs(p, t)] + left
    if wrong:
        sys.exit("run samples/monitoring/generate_monitoring.py again: " + ", ".join(wrong))
else:
    for path, text in files.items():
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    if left:
        sys.exit("no source for: " + ", ".join(left))
print(f"{len(files)} files")
