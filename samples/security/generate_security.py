"""Writes the policies of the mesh, Kubernetes, Kafka and Vault, and the documents about them (Day 10). Run from the repository root."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from security_docs import render_docs  # noqa: E402
from security_lib import Model, render  # noqa: E402

model = Model()
for path, text in {**render(model), **render_docs(model)}.items():
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        f.write(text)
