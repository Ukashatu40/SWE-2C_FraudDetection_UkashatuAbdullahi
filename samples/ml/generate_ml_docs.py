"""Generate the feature list and the fallback matrix from configs. Run from the repository root."""
import pathlib

from ml_lib import load, study_rows

features = load("configs/ml/features.yaml")
windows = {f["name"]: f for f in load("configs/features/windows.yaml")["features"]}
streams = {s["id"]: s for s in load("configs/features/windows.yaml")["streams"]}
SOURCE = {"request": "the transaction", "profile": "customer-profile, sent with the transaction", "batch": "daily job, Redis"}


def source(f):
    if f["tier"] != "realtime":
        return SOURCE[f["tier"]], "25 h" if f["tier"] == "batch" else "-"
    used = [windows[n] for n in f.get("needs", [f["name"]])]
    w = used[0]
    return f"{w['stream']}: {w['aggregate'].replace('_', ' ')} of {w['of'].split('.')[-1].replace('_', ' ')}, {w['duration']}", streams[w["stream"]]["retention"]


L = ["# Model features (generated)", "", "Generated from configs/ml/features.yaml by samples/ml/generate_ml_docs.py. Do not edit by hand. The design is in [feature-store.md](feature-store.md).", "",
     f"{len(features['features'])} features in the six categories of p.10. The time to live is the one of the Redis key.", ""]
for group in dict.fromkeys(f["group"] for f in features["features"]):
    L += [f"## {group.replace('_', ' and ').capitalize()}", "", "| Feature | Tier | Source | Time to live |", "|---|---|---|---|"]
    L += [f"| {f['name']} | {f['tier']} | {source(f)[0]} | {source(f)[1]} |" for f in features["features"] if f["group"] == group]
    L.append("")
L += ["## Named by the brief, not used yet", "", "| Feature | Reason |", "|---|---|"] + [f"| {f['name']} | {f['why']} |" for f in features["later"]]
pathlib.Path("docs/07-ml/feature-list.md").write_text("\n".join(L) + "\n", encoding="utf-8")

fallbacks, rows = load("configs/resilience/fallbacks.yaml"), study_rows()
normal = rows["Nothing"]


def accuracy(s):
    text = s.get("accuracy", "")
    if "study" in s:
        r = rows[s["study"]]
        text = f"Fraud not approved {r[0]} (normal {normal[0]}), declined {r[1]} (normal {normal[1]}), genuine customers with a step-up {r[3]} (normal {normal[3]}). {text}"
    return text.strip()


M = ["# Fallback of every service (generated)", "", "Generated from configs/resilience/fallbacks.yaml by samples/ml/generate_ml_docs.py. Do not edit by hand. Source: p.25. The patterns behind it are in [netflix.md](netflix.md).", "",
     "Percentages are SIMULATED, from the [decision study](../09-risk-scoring/decision-study.md). They compare situations and do not predict real detection rates. The alerts are in [the catalogue](../12-observability/alerts.md).", ""]
for path, title in (("decision", "On the decision path"), ("background", "In the background")):
    M += [f"## {title}", "", "| Service | Fallback | Effect on detection | Alert | Tested in the sample |", "|---|---|---|---|---|"]
    M += [f"| {s['service']} | {s['behaviour']} | {accuracy(s)} | {s['alert']['name']} ({s['alert']['severity']}): {s['alert']['condition']} | {'yes' if s['built'] else 'no'} |" for s in fallbacks["services"] if s["path"] == path]
    M.append("")
M += ["## Dependencies that are not services", "", "| Dependency | Fallback | Effect on detection | Alert |", "|---|---|---|---|"]
M += [f"| {d['name']} | {d['behaviour']} | {accuracy(d) or 'see above' if 'study' in d or 'Redis' in d['name'] else 'none'} | {d['alert']} |" for d in fallbacks["dependencies"]]
pathlib.Path("docs/14-case-studies/fallbacks.md").write_text("\n".join(M) + "\n", encoding="utf-8")
print(f"wrote docs/07-ml/feature-list.md ({len(features['features'])} features) and docs/14-case-studies/fallbacks.md ({len(fallbacks['services'])} services)")
