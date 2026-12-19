"""Shared helpers for the read model checker and generator (Day 6): staleness derivation and duration formatting."""

def derive_staleness(rm, out, engine):
    """Lower bound in seconds on how stale an output can be, from the engine settings and the topology."""
    nodes = {n["id"]: n for n in rm["nodes"]}
    base = (engine["commit_interval_ms"] + engine["sink_flush_ms"]) / 1000
    emit = out["emit"]
    if emit in ("on_update", "local_commit"):
        return base
    if emit == "periodic":
        return base + out["period_s"]
    if emit == "batch":
        return out["period_s"] + out["runtime_s"] + engine["sink_flush_ms"] / 1000
    if emit == "on_window_close":
        window, join = 0, 0
        stack, seen = [out["node"]], set()
        while stack:
            nid = stack.pop()
            if nid in seen:
                continue
            seen.add(nid)
            n = nodes[nid]
            if n["op"] == "window":
                window = max(window, n["window"]["size_s"] + n["window"]["grace_s"])
            if n["op"] == "join":
                join = max(join, n["join"]["within_s"])
            stack += n.get("inputs", [])
        return base + window + join
    raise ValueError(f"unknown emit mode {emit}")

def human(seconds):
    s = int(seconds)
    for unit, size in (("d", 86400), ("h", 3600), ("min", 60)):
        if s >= size and s % size == 0:
            return f"{s // size} {unit}"
    return f"{s} s"