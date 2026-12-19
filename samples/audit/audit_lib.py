"""Shared arithmetic for the audit design checker and generator (Part C4)."""
import math

def sizing(doc):
    c, ret = doc["sizing"], doc["retention"]
    def per_day(s, tx):
        return s["entries_per_tx"] * tx if "entries_per_tx" in s else s["entries_per_day"]
    def raw_gb_day(tx):
        return sum(per_day(s, tx) * s["bytes"] for s in c["per_type"]) / 1e9
    design_gb, today_gb = raw_gb_day(c["design_tx_per_day"]), raw_gb_day(c["today_tx_per_day"])
    entries = sum(per_day(s, c["design_tx_per_day"]) for s in c["per_type"])
    years_tb = design_gb * 365 * ret["design_years"] / 1000
    return {"design_gb": design_gb, "today_gb": today_gb, "entries": entries, "years_tb": years_tb,
            "compressed_tb": years_tb / c["compression"]}

def chain_numbers(doc, z):
    ch, seg = doc["chain"], doc["chain"]["segment"]
    avg_bytes = z["design_gb"] * 1e9 / z["entries"]
    peak_mb_s = ch["peak_entries_per_s"] * avg_bytes / 1e6
    hour_gb = z["design_gb"] / 24
    return {"depth": math.ceil(math.log2(seg["max_entries"])), "avg_bytes": avg_bytes, "peak_mb_s": peak_mb_s,
            "close_s": min(seg["max_seconds"], seg["max_entries"] / ch["peak_entries_per_s"]), "hour_gb": hour_gb,
            "inc_s": hour_gb * 1000 / ch["hash_mb_per_s_per_core"],
            "full_h": z["years_tb"] * 1e6 / (ch["hash_mb_per_s_per_core"] * ch["verify_cores"]) / 3600}