"""Train the model packages of configs/ml/training.yaml from data/out/features.csv. Started by train.sh.

Writes models/<version>/ (model.json, supervised.onnx, unsupervised.onnx, trees.json, samples.json) and
docs/07-ml/model-report.md. The data is synthetic, so every metric is SIMULATED.
"""
import csv
import datetime as dt
import hashlib
import json
import pathlib

import lightgbm as lgb
import numpy as np
import onnxruntime as ort
import yaml
from onnxmltools import convert_lightgbm
from onnxmltools.convert.common.data_types import FloatTensorType as LgbFloats
from sklearn.ensemble import IsolationForest
from sklearn.impute import SimpleImputer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score, brier_score_loss, roc_auc_score
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler

from forest_onnx import convert as convert_forest

ROOT = pathlib.Path(__file__).resolve().parents[3]
PLATFORM = ROOT / "samples/platform"
CONFIG_FILES = [ROOT / "configs/ml/features.yaml", ROOT / "configs/ml/training.yaml", ROOT / "configs/features/windows.yaml"]
cfg = yaml.safe_load(CONFIG_FILES[1].read_text())
specs = yaml.safe_load(CONFIG_FILES[0].read_text())["features"]
names = [f["name"] for f in specs]
SEED = cfg["seed"]


def sigmoid(z):
    return 1 / (1 + np.exp(-z))


# ---- data
source = PLATFORM / "data/out/features.csv"
with open(source) as f:
    reader = csv.reader(f)
    header = next(reader)
    assert header[5:] == names, "features.csv was exported with another feature list"
    table = list(reader)
at = np.array([int(r[2]) for r in table])
day = (at - at[0]) // 86400
card = np.array([r[1] for r in table])
y = np.array([int(r[3]) for r in table])
pattern = np.array([r[4] for r in table])
X = np.array([[float(v) if v else np.nan for v in r[5:]] for r in table], dtype=np.float32)
part = {k: (day >= a) & (day <= b) for k, (a, b) in cfg["split"].items()}
train, stop, calib, hold = (part[k] for k in ("train", "early_stopping", "calibration", "holdout"))
data_hash = hashlib.sha256(source.read_bytes()).hexdigest()
config_hash = hashlib.sha256(b"".join(p.read_bytes() for p in CONFIG_FILES)).hexdigest()[:16]


# ---- metrics
def recall_at(scores, labels, fpr):
    limit = np.quantile(scores[labels == 0], 1 - fpr)
    return float((scores[labels == 1] > limit).mean())


def metrics(scores):
    s, t = scores[hold], y[hold]
    return {"roc_auc": round(float(roc_auc_score(t, s)), 4), "pr_auc": round(float(average_precision_score(t, s)), 4),
            **{f"recall_at_fpr_{f:.1%}": round(recall_at(s, t, f), 4) for f in (0.001, 0.005, 0.01)}}


# ---- training
def trees_of(booster):
    """The trees as flat arrays, for SHAP values in Java."""
    result = []
    for tree in booster.dump_model()["tree_info"]:
        t = {k: [] for k in ("feature", "threshold", "left", "right", "missing_left", "value", "cover")}

        def visit(node):
            i = len(t["feature"])
            for v in t.values():
                v.append(0)
            if "leaf_value" in node:
                t["feature"][i], t["left"][i], t["right"][i] = -1, -1, -1
                t["value"][i], t["cover"][i] = node["leaf_value"], node.get("leaf_count", 1)
                return i
            assert node["decision_type"] == "<="
            t["feature"][i], t["threshold"][i], t["cover"][i] = node["split_feature"], node["threshold"], node["internal_count"]
            # Without missing values in the training data LightGBM reads a missing value as zero.
            t["missing_left"][i] = int(node["default_left"] if node["missing_type"] == "NaN" else 0 <= node["threshold"])
            t["left"][i] = visit(node["left_child"])
            t["right"][i] = visit(node["right_child"])
            return i

        visit(tree["tree_structure"])
        result.append(t)
    return result


def supervised(package, hidden=None):
    use, check = (part_rows & (pattern != hidden) if hidden else part_rows for part_rows in (train, stop))
    up = set(package.get("monotone_up", []))
    assert up <= set(names), up - set(names)
    params = {"objective": "binary", "metric": "average_precision", "verbosity": -1, "seed": SEED, "deterministic": True, "force_row_wise": True, "num_threads": 4, **cfg["supervised"]["params"]}
    if up:
        params |= {"monotone_constraints": [int(n in up) for n in names], "monotone_constraints_method": "advanced"}
    return lgb.train(params, lgb.Dataset(X[use], y[use], feature_name=names), cfg["supervised"]["rounds"], valid_sets=[lgb.Dataset(X[check], y[check])],
                     callbacks=[lgb.early_stopping(cfg["supervised"]["stop_after"], verbose=False)])


def platt(raw):
    m = LogisticRegression(alpha=1e-6).fit(raw[calib].reshape(-1, 1), y[calib])
    return float(m.coef_[0][0]), float(m.intercept_[0])


forest = make_pipeline(SimpleImputer(strategy="median"), IsolationForest(n_estimators=cfg["unsupervised"]["trees"], max_samples=cfg["unsupervised"]["rows_per_tree"], random_state=SEED))
forest.fit(X[train])  # no labels
medians = [float(v) for v in forest[0].statistics_]
forest_onnx = convert_forest(forest[0], forest[1], len(names))
forest_raw = -forest.decision_function(X)  # higher is stranger
fa, fb = platt(forest_raw)
baseline = make_pipeline(SimpleImputer(strategy="median"), StandardScaler(), LogisticRegression(max_iter=2000, alpha=10)).fit(X[train], y[train])


def run_onnx(path, x):
    session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
    return session.run(None, {session.get_inputs()[0].name: x})


novelty_limit = float(np.quantile(forest_raw[calib & (y == 0)], 1 - cfg["ensemble"]["novelty"]["genuine_share"]))
report, summary, bands = {}, {}, {}
holdout_scores = {}
for package in cfg["packages"]:
    out = PLATFORM / "models" / package["version"]
    out.mkdir(parents=True, exist_ok=True)
    booster = supervised(package)
    raw = booster.predict(X, raw_score=True)
    ga, gb = platt(raw)
    stack = LogisticRegression(alpha=1e-6).fit(np.c_[raw, forest_raw][calib], y[calib])
    cs, cu = (float(v) for v in stack.coef_[0])
    c0 = float(stack.intercept_[0])
    if cu < 0:  # the unsupervised model must never lower a score
        cs, c0, cu = ga, gb, 0.0
    w = cfg["ensemble"]["weights"]
    p_sup, p_uns = sigmoid(ga * raw + gb), sigmoid(fa * forest_raw + fb)
    combos = {"stacking": sigmoid(cs * raw + cu * forest_raw + c0), "weighted_average": w["supervised"] * p_sup + w["unsupervised"] * p_uns, "maximum": np.maximum(p_sup, p_uns)}
    final = combos[cfg["ensemble"]["strategy"]]
    nov = cfg["ensemble"]["novelty"]
    strange = forest_raw > novelty_limit
    lifted = np.where(strange, np.maximum(final, nov["floor"]), final)

    onnx_model = convert_lightgbm(booster, initial_types=[("input", LgbFloats([None, len(names)]))], target_opset=15, zipmap=False)
    (out / "supervised.onnx").write_bytes(onnx_model.SerializeToString())
    (out / "unsupervised.onnx").write_bytes(forest_onnx.SerializeToString())
    (out / "trees.json").write_text(json.dumps(trees_of(booster), separators=(",", ":")))

    # The converted models must give the same answer as the originals.
    p = run_onnx(out / "supervised.onnx", X[hold])[1][:, 1]
    diff = np.abs(p - booster.predict(X[hold]))
    assert diff.max() < 1e-4, f"supervised model changed in conversion: {diff.max()}"
    u = -run_onnx(out / "unsupervised.onnx", X[hold])[0].ravel()
    diff_u = np.abs(u - forest_raw[hold])
    assert diff_u.max() < 1e-5, f"unsupervised model changed in conversion: {diff_u.max()}"

    rng = np.random.default_rng(SEED)
    pick = np.sort(np.r_[rng.choice(np.where(hold & (y == 1))[0], 30, replace=False), rng.choice(np.where(hold & (y == 0))[0], 70, replace=False)])
    shap = booster.predict(X[pick], pred_contrib=True)
    (out / "samples.json").write_text(json.dumps([{"input": [None if np.isnan(v) else float(v) for v in X[i]], "supervised_raw": float(raw[i]), "unsupervised_raw": float(forest_raw[i]),
                                                   "probability": float(lifted[i]), "shap": [float(v) for v in shap[k][:-1]], "shap_base": float(shap[k][-1])} for k, i in enumerate(pick)]))

    # Reference for drift monitoring: ten bins per feature from training, the score distribution from days the model has not seen.
    bins = []
    for j, n in enumerate(names):
        v = X[train, j]
        known = v[~np.isnan(v)]
        edges = sorted({float(e) for e in np.quantile(known, np.arange(0.1, 1, 0.1), method="lower")} - {float(known.max())})
        counts = np.bincount(np.searchsorted(edges, known, side="left"), minlength=len(edges) + 1)
        bins.append({"feature": n, "edges": edges, "shares": [round(float(c), 6) for c in [*(counts / len(v)), np.isnan(v).mean()]]})
    logit = np.log(np.clip(final, 1e-9, 1 - 1e-9) / (1 - np.clip(final, 1e-9, 1 - 1e-9)))[calib]
    grid = sorted({float(e) for e in np.quantile(logit, np.arange(0.005, 1, 0.005))})
    m = metrics(final)
    (out / "model.json").write_text(json.dumps({
        "model_id": "card-fraud", "version": package["version"], "change": package["change"], "status": "VALIDATED",
        "training": {"from_day": cfg["split"]["train"][0], "to_day": cfg["split"]["train"][1], "rows": int(train.sum()), "fraud_rows": int(y[train].sum()), "data": "synthetic", "data_sha256": data_hash,
                     "config_fingerprint": config_hash, "trained_on": dt.date.today().isoformat()},
        "validation": {"basis": "SIMULATED, holdout by time", "rows": int(hold.sum()), "fraud_rows": int(y[hold].sum()), **m},
        "approval": {"approver": None, "approved_on": None, "deployed_on": None},
        "features": names, "defaults": dict(zip(names, medians)),
        "models": {"supervised": {"type": cfg["supervised"]["type"], "file": "supervised.onnx", "trees": booster.best_iteration, "sha256": hashlib.sha256((out / "supervised.onnx").read_bytes()).hexdigest(), "calibration": [ga, gb]},
                   "unsupervised": {"type": cfg["unsupervised"]["type"], "file": "unsupervised.onnx", "trees": cfg["unsupervised"]["trees"], "sha256": hashlib.sha256((out / "unsupervised.onnx").read_bytes()).hexdigest(), "calibration": [fa, fb]}},
        "ensemble": {"strategy": cfg["ensemble"]["strategy"], "stacking": {"supervised": cs, "unsupervised": cu, "intercept": c0}, "weights": w,
                     "novelty": {"unsupervised_above": novelty_limit, "floor": nov["floor"]}},
        "reference": {"features": bins, "score_logit_edges": grid, "score_cdf": [round(float((logit <= e).mean()), 6) for e in grid]},
    }, indent=1) + "\n")
    holdout_scores[package["version"]] = final
    bands[package["version"]] = [(np.mean(s[hold & (y == 1)] >= 0.2), np.mean(s[hold & (y == 0)] >= 0.2)) for s in (final, lifted)]
    report[package["version"]] = {"supervised only": p_sup, **{f"ensemble, {k.replace('_', ' ')}": v for k, v in combos.items()}}
    summary[package["version"]] = {"trees": booster.best_iteration, "stack": (cs, cu, c0), "conversion": float(diff.max()), "size": sum(f.stat().st_size for f in out.iterdir()), "gain": sorted(zip(booster.feature_importance("gain"), names), reverse=True)[:10],
                                   "brier": brier_score_loss(y[hold], final[hold])}

# ---- report
first, second = (p["version"] for p in cfg["packages"][:2])
s1, s2 = holdout_scores[first], holdout_scores[second]
cards = np.unique(card[hold])
index = {c: np.where(hold & (card == c))[0] for c in cards}
rng = np.random.default_rng(SEED)
gains = []
for _ in range(300):
    rows = np.concatenate([index[c] for c in rng.choice(cards, len(cards))])
    gains.append(average_precision_score(y[rows], s2[rows]) - average_precision_score(y[rows], s1[rows]))
low, high = np.quantile(gains, [0.025, 0.975])


def row(name, scores):
    m = metrics(scores)
    return f"| {name} | " + " | ".join(f"{v:.4f}" if k.endswith("auc") else f"{v:.1%}" for k, v in m.items()) + " |"


lines = ["# Model report (generated)", "", "Generated by samples/platform/training/train.py. Do not edit by hand.", "",
         "**SIMULATED.** The data is invented. The report shows that the pipeline works and compares models with each other. It does not predict detection rates for ShieldPay. The fraud patterns come from a few waves, so the figures move a lot from wave to wave.", "",
         "| Part | Days | Transactions | Fraud |", "|---|---|---:|---:|"]
lines += [f"| {k.replace('_', ' ')} | {a} to {b} | {part[k].sum():,} | {y[part[k]].sum():,} |" for k, (a, b) in cfg["split"].items()]
lines += ["", "## Holdout results", "", "Recall is the share of fraud found when the given share of genuine transactions is flagged.", "",
          "| Model | ROC AUC | PR AUC | Recall at 0.1% | Recall at 0.5% | Recall at 1.0% |", "|---|---:|---:|---:|---:|---:|",
          row("Logistic regression (baseline)", baseline.predict_proba(X)[:, 1]), row("Isolation forest only, no labels", forest_raw)]
for v, r in report.items():
    lines += [row(f"{v}: {k}", s) for k, s in r.items()]
limits = {v: np.quantile(s[hold & (y == 0)], 0.995) for v, s in holdout_scores.items()}
lines += ["", "## Recall by fraud pattern, at 0.5% of genuine transactions", "", f"| Pattern | Fraud in holdout | {first} | {second} |", "|---|---:|---:|---:|"]
for q in sorted(set(pattern[hold & (y == 1)])):
    k = hold & (pattern == q)
    lines.append(f"| {q.replace('_', ' ')} | {k.sum()} | {(s1[k] > limits[first]).mean():.1%} | {(s2[k] > limits[second]).mean():.1%} |")
lines += ["", "## Fraud that nobody has labelled yet", "",
          f"For each row the supervised model ({second}) was trained again without that pattern, as if it were new. The isolation forest never sees labels. Recall of the hidden pattern at 0.5% of genuine transactions. "
          "Half and half flags 0.25% with each model, so it costs about the same.", "", "| Hidden pattern | Supervised | Isolation forest | Half and half |", "|---|---:|---:|---:|"]
genuine = hold & (y == 0)
for q in sorted(set(pattern[hold & (y == 1)])):
    k = hold & (pattern == q)
    blind = supervised(cfg["packages"][1], hidden=q).predict(X, raw_score=True)
    cut = lambda s, f: s[k] > np.quantile(s[genuine], 1 - f)  # noqa: E731
    lines.append(f"| {q.replace('_', ' ')} | {cut(blind, 0.005).mean():.1%} | {cut(forest_raw, 0.005).mean():.1%} | {(cut(blind, 0.0025) | cut(forest_raw, 0.0025)).mean():.1%} |")
lines += ["", f"The stacking weights are learned from labels, so they almost ignore the isolation forest. But it finds new patterns that the supervised model misses. Therefore a transaction that is stranger than {1 - cfg['ensemble']['novelty']['genuine_share']:.2%} of genuine ones gets a score of at least {cfg['ensemble']['novelty']['floor'] * 1000:.0f}: enough to ask for a step-up, never enough to decline.", "",
          "| Share with a score of 200 or more | Fraud, without this rule | Fraud, with it | Genuine, without | Genuine, with |", "|---|---:|---:|---:|---:|"]
lines += [f"| {v} | {b[0][0]:.1%} | {b[1][0]:.1%} | {b[0][1]:.2%} | {b[1][1]:.2%} |" for v, b in bands.items()]
lines += ["", "## Calibration", "", "A score of 800 should mean that 8 of 10 such transactions are fraud.", "", f"| Score of {first} | Transactions | Mean score | Fraud found |", "|---|---:|---:|---:|"]
for a, b in ((0, 200), (200, 600), (600, 800), (800, 1001)):
    k = hold & (s1 * 1000 >= a) & (s1 * 1000 < b)
    lines.append(f"| {a} to {min(b - 1, 1000)} | {k.sum():,} | {s1[k].mean() * 1000 if k.any() else 0:.0f} | {y[k].mean() if k.any() else 0:.1%} |")
lines += ["", "## Champion and challenger", "", f"PR AUC of {second} minus {first}: {average_precision_score(y[hold], s2[hold]) - average_precision_score(y[hold], s1[hold]):+.4f}, 95% interval {low:+.4f} to {high:+.4f} (300 samples of whole cards). "
          + ("The interval contains zero, so this data does not show which one is better." if low <= 0 <= high else "The interval does not contain zero."), "",
          "## Packages", "", "| Item | " + " | ".join(summary) + " |", "|---|" + "---:|" * len(summary),
          "| Trees of the supervised model | " + " | ".join(str(v["trees"]) for v in summary.values()) + " |",
          "| Stacking weight, supervised (log-odds) | " + " | ".join(f"{v['stack'][0]:.3f}" for v in summary.values()) + " |",
          "| Stacking weight, unsupervised | " + " | ".join(f"{v['stack'][1]:.3f}" for v in summary.values()) + " |",
          "| Brier score | " + " | ".join(f"{v['brier']:.5f}" for v in summary.values()) + " |",
          "| Largest difference after conversion to ONNX | " + " | ".join(f"{v['conversion']:.1e}" for v in summary.values()) + " |",
          "| Size of the package | " + " | ".join(f"{v['size'] / 1024:,.0f} KB" for v in summary.values()) + " |",
          "", f"Most important features of {first}, by gain: " + ", ".join(n for _, n in summary[first]["gain"]) + ".", ""]
target = ROOT / "docs/07-ml/model-report.md"
target.parent.mkdir(parents=True, exist_ok=True)
target.write_text("\n".join(lines))
print("\n".join(lines))
