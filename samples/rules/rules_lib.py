"""Shared loading code for the rule checker and the rule document generator."""
import glob

import yaml

CATEGORIES = {"velocity": 5, "amount": 3, "geographic": 3, "merchant_category": 3, "watchlist": 2, "behavioural": 2, "device_network": 2}  # brief p.32
DEFAULT_STREAM = {"cardholder": "card_all", "device": "device_all", "network": "network_all", "terminal": "terminal_all"}
UNITS = {"s": 1, "m": 60, "h": 3600, "d": 86400}


def load(path):
    with open(path, encoding="utf-8") as f:
        return yaml.safe_load(f)


def load_rules(pattern="configs/rules/catalogue/*.yaml"):
    rules = [r for path in sorted(glob.glob(pattern)) for r in load(path)["rules"]]
    return sorted(rules, key=lambda r: (r["priority"], r["rule_id"]))


def seconds(duration):
    return int(duration[:-1]) * UNITS[duration[-1]]


def comparisons(condition):
    """Yield every comparison in a condition tree."""
    for key in ("and", "or"):
        if key in condition:
            for child in condition[key]:
                yield from comparisons(child)
            return
    if "not" in condition:
        yield from comparisons(condition["not"])
    else:
        yield condition


def stream_of(rule, window):
    return window.get("stream") or DEFAULT_STREAM.get(rule["entity_scope"])


def feature_for(rule, comparison, registry):
    """The registered feature that answers a temporal window, or None."""
    w = comparison["temporal_window"]
    aggregate = "count_distinct" if w.get("distinct") else w["aggregate"]
    for f in registry["features"]:
        if (f["stream"], f["aggregate"], f["of"], seconds(f["duration"])) == (stream_of(rule, w), aggregate, comparison["field"], seconds(w["duration"])):
            return f
    return None
