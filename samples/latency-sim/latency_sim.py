"""Monte Carlo check of the decision-path latency budget (Day 3).

Every stage is modelled as lognormal, fitted to a TARGET p50 and p99 (not measured).
Parallel groups take the max. Deadlines cap a stage (the caller stops waiting and uses a fallback).
f is the share of log-variance shared by all stages in one request (0 = independent tails,
higher = correlated tails from GC pauses, noisy neighbours, shared Redis).
Marginal p50 and p99 of each stage are preserved for every f.

Usage: pip install numpy
       python latency_sim.py        # TARGET budget
       python latency_sim.py 2.0    # every stage p99 doubled
       python latency_sim.py 1.0 5 15   # graph written before it is read, p50 and p99 of the write in ms (Day 9)
"""
import sys
import numpy as np

# Multiplies every stage p99 (p50 and deadlines unchanged). 1.0 = the TARGET budget.
TAIL = float(sys.argv[1]) if len(sys.argv) > 1 else 1.0

GRAPH_WRITE = tuple(map(float, sys.argv[2:4])) if len(sys.argv) > 3 else None

N = 2_000_000
Z99 = 2.3263478740408408
rng = np.random.default_rng(42)


def run(f):
    zc = rng.standard_normal(N)

    def stage(p50, p99):
        sigma = np.log(p99 * TAIL / p50) / Z99
        z = np.sqrt(f) * zc + np.sqrt(1 - f) * rng.standard_normal(N)
        return p50 * np.exp(sigma * z)

    ingest = stage(1, 2) + np.minimum(stage(3, 8), 20)  # check and hash, then store the arrival (since Day 10 before enrichment)
    profile, geo = stage(3, 8), stage(1, 2)
    device = np.minimum(stage(5, 15), 15)      # 15 ms timeout, then fallback
    enrich = np.maximum.reduce([profile, geo, device])
    hop, pre = stage(1, 3), stage(1, 2)
    rule = np.minimum(stage(6, 20), 30)
    anom = np.minimum(stage(6, 18), 25)
    graph = stage(8, 25)
    if GRAPH_WRITE:
        graph = graph + stage(*GRAPH_WRITE)
    graph = np.minimum(graph, 35)
    fan = np.maximum.reduce([rule, anom, graph])
    agg = stage(1, 5)
    persist2 = np.minimum(stage(3, 8), 20)
    record = np.minimum(stage(3, 8), 20)  # ingestion stores the decision and the enriched event
    x = ingest + enrich + hop + pre + fan + agg + persist2 + record
    y = x + stage(3, 10) + stage(2, 5)
    degraded = (rule >= 30) | (anom >= 25) | (graph >= 35)
    q = lambda a: np.percentile(a, [50, 95, 99])
    return q(x), q(y), degraded.mean() * 100


print("f    X p50/p95/p99 (ms)        Y p50/p95/p99 (ms)        degraded %")
for f in (0.0, 0.5, 0.8):
    x, y, d = run(f)
    print(f"{f:<4} {x[0]:5.1f} {x[1]:5.1f} {x[2]:5.1f}          {y[0]:5.1f} {y[1]:5.1f} {y[2]:5.1f}          {d:.2f}")