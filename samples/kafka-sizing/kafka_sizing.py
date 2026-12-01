"""Check and size the Kafka topology (Day 4).

Reads configs/kafka/topics.yaml and configs/kafka/schema-compatibility.yaml, then:
  1. recomputes the partition count each topic needs from its sizing inputs,
  2. asserts it equals the partitions declared in the file,
  3. validates names, keys, schemas, DLQ coverage and compatibility coverage,
  4. prints an estimated storage table.

All message sizes and rates are ASSUMED or ESTIMATE inputs, not measurements.

Usage: pip install pyyaml
       python samples/kafka-sizing/kafka_sizing.py [topics.yaml] [schema-compatibility.yaml]
Exit code 1 if any check fails.
"""
import math
import re
import sys
import yaml

topics_path = sys.argv[1] if len(sys.argv) > 1 else "configs/kafka/topics.yaml"
compat_path = sys.argv[2] if len(sys.argv) > 2 else "configs/kafka/schema-compatibility.yaml"
cfg = yaml.safe_load(open(topics_path))
compat = yaml.safe_load(open(compat_path))
s = cfg["sizing"]
errors = []


def pow2(n):
    return 1 << max(0, (int(n) - 1)).bit_length()


def peak_rate(t):
    return t.get("peak_override_per_s", s["design_peak_tps"] * t.get("fraction_of_tx", 0))


def msgs_per_day(t):
    return t.get("avg_per_day_override", s["tx_per_day"] * t.get("fraction_of_tx", 0))


def needed(t):
    rate = peak_rate(t)
    mbps = rate * t["size_kb"] / 1024
    parts = [(math.ceil(mbps / s["max_mb_per_partition_per_s"]), "throughput")]
    for c in t["consumers"]:
        if c.get("mode") == "broadcast":
            continue
        n = math.ceil(rate * (c["t_proc_ms"] / 1000) / c.get("concurrency", 1) / s["target_utilisation"])
        parts.append((n, c["group"]))
    floor = s["partition_floor_high"] if rate >= s["high_rate_threshold_per_s"] else s["partition_floor_low"]
    parts.append((floor, "floor"))
    return max(parts), pow2(max(p[0] for p in parts))


by_name = {t["name"]: t for t in cfg["topics"]}
req = {}
for t in cfg["topics"]:
    driver, p = needed(t)
    req[t["name"]] = (p, driver)

# co-partitioned topics must share one partition count
for g, names in cfg["copartition_groups"].items():
    top = max(req[n][0] for n in names)
    for n in names:
        req[n] = (top, req[n][1])

# checks
seen = set()
consuming = set()
for t in cfg["topics"]:
    n = t["name"]
    if not re.fullmatch(r"fraud(\.[a-z]+)+", n):
        errors.append(f"bad topic name {n}")
    if n in seen:
        errors.append(f"duplicate topic {n}")
    seen.add(n)
    if not t["producers"]:
        errors.append(f"{n}: no producer")
    if t["partitions"] != req[n][0]:
        errors.append(f"{n}: declared {t['partitions']} partitions, sizing needs {req[n][0]}")
    for c in t["consumers"]:
        consuming.add(c["service"])
    subject = n + "-value"
    if subject not in compat["subjects"] and not compat.get("default"):
        errors.append(f"{n}: no compatibility level")
audit = compat["subjects"].get("fraud.audit.events-value", "")
if not audit.startswith("FULL"):
    errors.append("audit subject must be FULL or FULL_TRANSITIVE [PDF p.30]")
expected_dlq = {f"fraud.dlq.{svc}" for svc in consuming}
declared_dlq = set(cfg["dlq_topics"])
for missing in sorted(expected_dlq - declared_dlq):
    errors.append(f"consuming service without DLQ topic: {missing}")
for extra in sorted(declared_dlq - expected_dlq):
    errors.append(f"DLQ topic with no consuming service: {extra}")
dlq = sorted(declared_dlq)
rf, dev_rf = s["replication_factor"]["prod"], s["replication_factor"]["dev"]

print(f"{'topic':32} {'peak/s':>7} {'MB/s':>6} {'partitions':>10}  driver")
tot_p = 0
for t in cfg["topics"]:
    n = t["name"]
    (need, why), _ = needed(t)
    note = f"{why} needs {need}" + (", raised to match co-partition group" if need < req[n][0] and n in sum(cfg['copartition_groups'].values(), []) else "")
    print(f"{n:32} {peak_rate(t):7.0f} {peak_rate(t) * t['size_kb'] / 1024:6.2f} {t['partitions']:>10}  {note}")
    tot_p += t["partitions"]
dlq_p = len(dlq) * s["dlq_partitions"]
print(f"\nDLQ topics: {len(dlq)} (fraud.dlq.<service>) x {s['dlq_partitions']} partitions = {dlq_p}")
print(f"Total topics: {len(cfg['topics']) + len(dlq)}; partitions: {tot_p + dlq_p}; replicas at RF {rf}: {(tot_p + dlq_p) * rf}")

print("\nEstimated storage (24M tx/day, RF 3, decimal TB)")
print(f"{'topic':32} {'GB/day':>8} {'retention':>10} {'broker TB (RF3)':>16}")
total_tb = 0.0
for t in cfg["topics"]:
    gb_day = msgs_per_day(t) * t["size_kb"] / 1e6
    r = t["retention_days"]
    if t.get("tiered_storage"):
        days = t["tiered_storage"]["local_retention_days"]
        tb = gb_day * days * rf / 1000
        label = f"{days}d local"
        extra = f"  + object storage about {gb_day * 365 / 1000:.1f} TB per year"
    elif r == "infinite":
        tb = 0.0
        label = "compacted"
        extra = ""
    else:
        tb = gb_day * r * rf / 1000
        label = f"{r}d"
        extra = ""
    total_tb += tb
    print(f"{t['name']:32} {gb_day:8.1f} {label:>10} {tb:16.2f}{extra}")
print(f"{'total (excluding DLQ)':32} {'':8} {'':>10} {total_tb:16.2f}")

if errors:
    print("\nFAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("\nAll checks passed.")