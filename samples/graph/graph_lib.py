"""Shared by the checker and the sample queries of the graph."""
import hashlib
import pathlib

GRAPH = pathlib.Path("configs/graph")


def cypher(name):
    """A Cypher file without its comment lines."""
    return "\n".join(line for line in (GRAPH / f"{name}.cypher").read_text(encoding="utf-8").splitlines() if not line.strip().startswith("//")).strip()


def _digest(files):
    digest = hashlib.sha256()
    for f in files:
        digest.update(f.name.encode() + f.read_bytes())
    return digest.hexdigest()[:16]


def queries_fingerprint():
    return _digest([GRAPH / "policy.yaml", GRAPH / "schema.yaml", *sorted((GRAPH / "queries").glob("*.cypher")), *sorted((GRAPH / "templates").glob("*.cypher")), *(GRAPH / f"updates/{n}.cypher" for n in ("identities", "labels", "transactions"))])


def study_files():
    """The same files in the same order as Fingerprints.graphFiles in samples/platform/ml-evaluation."""
    return [GRAPH / "policy.yaml", *(GRAPH / f"queries/{n}.cypher" for n in ("lookup", "project", "louvain", "communities", "community-members", "centrality")), *sorted((GRAPH / "templates").glob("*.cypher")),
            *(GRAPH / f"updates/{n}.cypher" for n in ("identities", "labels", "transactions"))]


def study_fingerprint():
    return _digest(study_files())
