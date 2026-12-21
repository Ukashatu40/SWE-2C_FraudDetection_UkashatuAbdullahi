"""Writes configs/otel, configs/logging and docs/12-observability/{logging,tracing,sla}.md from configs/observability (Day 13).

With --check nothing is written: the command fails when a file differs from its sources or is left over.
"""
import glob
import os
import sys

from observability_lib import render

files = render()
keep = set(files) | {"configs/logging/mask.lua"}
left = [p for pattern in ("configs/otel/*", "configs/logging/*", "configs/logging/elasticsearch/*") for p in glob.glob(pattern) if os.path.isfile(p) and p not in keep]
if "--check" in sys.argv:
    def differs(path, text):
        try:
            return open(path, encoding="utf-8").read() != text
        except FileNotFoundError:
            return True
    wrong = [p for p, t in files.items() if differs(p, t)] + left
    if wrong:
        sys.exit("run samples/observability/generate_observability.py again: " + ", ".join(wrong))
else:
    for path, text in files.items():
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    if left:
        sys.exit("no source for: " + ", ".join(left))
print(f"{len(files)} files")
