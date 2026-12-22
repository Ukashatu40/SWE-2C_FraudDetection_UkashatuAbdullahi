"""Writes the delivery files from configs/delivery (Day 14): Dockerfiles, samples/kubernetes, samples/helm, the workflow
and docs/11-infrastructure, docs/13-dr.

With --check nothing is written: the command fails when a file differs from its sources or is left over.
"""
import glob
import os
import sys

from delivery_docs import documents
from delivery_lib import Delivery, render

d = Delivery()
files = render(d)
files.update(documents(d))
generated = ("samples/kubernetes/**/*.yaml", "samples/helm/**/*", "docs/13-dr/*.md", "diagrams/deployment/*.md")
left = [p for pattern in generated for p in glob.glob(pattern, recursive=True) if os.path.isfile(p) and p not in files]
if "--check" in sys.argv:
    def differs(path, text):
        try:
            return open(path, encoding="utf-8").read() != text
        except FileNotFoundError:
            return True
    wrong = [p for p, t in files.items() if differs(p, t)] + left
    if wrong:
        sys.exit("run samples/delivery/generate_delivery.py again: " + ", ".join(wrong))
else:
    for path, text in files.items():
        os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)
    if left:
        sys.exit("no source for: " + ", ".join(left))
print(f"{len(files)} files")
