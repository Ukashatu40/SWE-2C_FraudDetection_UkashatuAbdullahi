"""Writes configs/gateway/envoy.yaml and docs/05-apis/gateway-reference.md (Day 11). Run from the repository root."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gateway_lib import Gateway, render  # noqa: E402

for path, text in render(Gateway()).items():
    with open(path, "w") as f:
        f.write(text)
