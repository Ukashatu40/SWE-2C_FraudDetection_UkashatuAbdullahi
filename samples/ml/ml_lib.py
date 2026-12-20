"""Shared by the checker and the generator of the ML documents."""
import hashlib
import pathlib
import re
import sys

import yaml

sys.path.append(str(pathlib.Path(__file__).resolve().parents[1] / "graph"))
from graph_lib import study_files as graph_files  # noqa: E402

STUDY = "docs/09-risk-scoring/decision-study.md"
TRAINING_FILES = ["configs/ml/features.yaml", "configs/ml/training.yaml", "configs/features/windows.yaml"]


def load(path):
    return yaml.safe_load(pathlib.Path(path).read_text(encoding="utf-8"))


def training_fingerprint():
    return hashlib.sha256(b"".join(pathlib.Path(p).read_bytes() for p in TRAINING_FILES)).hexdigest()[:16]


def study_files(champion):
    """In the order of DecisionStudy.java."""
    return [*sorted(map(str, pathlib.Path("configs/rules/catalogue").glob("*.yaml"))), "configs/rules/rule-set.yaml", "configs/rules/reference-sample.yaml", "configs/features/windows.yaml", "configs/ml/features.yaml",
            "configs/ml/training.yaml", "configs/ml/deployment.yaml", "configs/risk-scoring/policy.yaml", f"samples/platform/models/{champion}/model.json", *map(str, graph_files())]


def study_fingerprint(champion):
    digest = hashlib.sha256()
    for f in map(pathlib.Path, study_files(champion)):
        digest.update(f.name.encode() + f.read_bytes())
    return digest.hexdigest()[:16]


def study_rows():
    """The failure table of the study: name -> cells."""
    text = pathlib.Path(STUDY).read_text(encoding="utf-8")
    section = text.split("## What a failure costs")[1].split("##")[0]
    rows = [[c.strip() for c in line.strip("|").split("|")] for line in section.splitlines() if line.startswith("|")][2:]
    return {r[0]: r[1:] for r in rows}


def twelve_services():
    table = pathlib.Path("docs/03-architecture/service-decomposition.md").read_text(encoding="utf-8")
    return re.findall(r"^\| \d+ +\| ([a-z-]+) ", table, re.M)
