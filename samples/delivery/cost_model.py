"""Cost model for the CFO (brief p.19, p.21; SIM-04).

Reads configs/delivery/cost.yaml with the pods of services.yaml and the cells of regions.yaml, and writes:
  docs/11-infrastructure/cost-model.xlsx  the workbook: every result is a formula over labelled inputs, so the CFO can change one
  docs/11-infrastructure/cost-model.md    the same results in words, with the inputs that move them most

The results are computed twice: as spreadsheet formulas and here in Python (expected()). cost_model_test.py recalculates the
workbook in LibreOffice and requires both to agree, so a wrong cell reference cannot hide behind a clean recalculation.

  python samples/delivery/cost_model.py           write both files (the workbook without cached values; the test adds them)
  python samples/delivery/cost_model.py --check   fail if a file differs from what the sources give
"""
import argparse
import math
import os
import sys

import yaml
from openpyxl import Workbook, load_workbook
from openpyxl.comments import Comment
from openpyxl.styles import Alignment, Font, PatternFill
from openpyxl.utils import get_column_letter
from openpyxl.workbook.properties import CalcProperties

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from delivery_lib import Delivery  # noqa: E402

XLSX = "docs/11-infrastructure/cost-model.xlsx"
MD = "docs/11-infrastructure/cost-model.md"
CELLS = ("india", "singapore", "eu")
SCENARIOS = ("1x", "3x", "10x")
HOURS = "{days_per_month}*24"

FONT = "Arial"
BLUE, GREEN, BLACK = "0000FF", "008000", "000000"
USD = '$#,##0;($#,##0);"-"'
USD_FINE = '$0.00000;($0.00000);"-"'
NUM = '#,##0;(#,##0);"-"'
NUM2 = '#,##0.00;(#,##0.00);"-"'
PCT = '0.0%;(0.0%);"-"'
KEY = PatternFill("solid", fgColor="FFFF00")


class Book:
    """Workbook with named inputs: formulas are written with {name} placeholders and resolved to absolute cell references."""

    def __init__(self):
        self.wb = Workbook()
        self.wb.remove(self.wb.active)
        self.refs = {}

    def sheet(self, title, widths):
        ws = self.wb.create_sheet(title)
        for i, w in enumerate(widths, 1):
            ws.column_dimensions[get_column_letter(i)].width = w
        return ws

    def name(self, key, ws, row, col):
        self.refs[key] = f"'{ws.title}'!${get_column_letter(col)}${row}"

    def f(self, text, here=None):
        """Formula with {name} placeholders; a reference to a cell on the same sheet drops the sheet name."""
        out = text
        for key in sorted(self.refs, key=len, reverse=True):
            ref = self.refs[key]
            if here is not None and ref.startswith(f"'{here.title}'!"):
                ref = ref.split("!", 1)[1]
            out = out.replace("{" + key + "}", ref)
        assert "{" not in out, f"unknown name in {text}"
        return "=" + out


def put(ws, row, col, value, fmt=None, color=BLACK, bold=False, fill=None, wrap=False, comment=None):
    c = ws.cell(row=row, column=col, value=value)
    c.font = Font(name=FONT, color=color, bold=bold, size=10)
    if fmt:
        c.number_format = fmt
    if fill:
        c.fill = fill
    if wrap:
        c.alignment = Alignment(wrap_text=True, vertical="top")
    if comment:
        c.comment = Comment(comment, "cost_model.py")
    return c


def header(ws, row, titles):
    for i, t in enumerate(titles, 1):
        put(ws, row, i, t, bold=True, wrap=True)
    ws.freeze_panes = ws.cell(row=row + 1, column=1)


# ------------------------------------------------------------------ the model as data
class Model:
    def __init__(self, root="."):
        self.root = root
        self.d = Delivery()
        with open(f"{root}/configs/delivery/cost.yaml") as f:
            self.c = yaml.safe_load(f)
        self.inputs = {}  # name: (value, unit, label, why, key)
        for group in ("volume", "compute", "stores", "roi", "legacy"):
            for k, v in self.c[group].items():
                if isinstance(v, dict) and "value" in v:
                    if isinstance(v["value"], dict):
                        for sub, x in v["value"].items():
                            self.inputs[f"{k}_{sub}"] = (x, v["label"], v["why"])
                    else:
                        self.inputs[k] = (v["value"], v["label"], v["why"])
        for k, v in self.c["prices"]["assumed"].items():
            self.inputs[k] = (v["value"], v["label"], v["why"])
        fee = self.c["build_vs_buy"]["vendor_fee_per_payment_usd"]
        self.inputs["vendor_fee_per_payment_usd"] = (fee["value"], fee["label"], fee["why"])
        cells = self.d.regions["cells"]
        total = sum(cells[c]["share_of_volume"] for c in CELLS)
        for c in CELLS:
            self.inputs[f"weight_{c}"] = (cells[c]["share_of_volume"], "ASSUMED", f"regions.yaml share_of_volume of the {c} cell")
        for c in CELLS:  # a formula in the workbook: the weights, normalised
            self.inputs[f"share_{c}"] = (cells[c]["share_of_volume"] / total, "ESTIMATE", f"the {c} cell's part of the payments: its weight over the sum of the weights")
        self.inputs["standby_share"] = (self.d.regions["standby"]["pods_share"], "ASSUMED", "regions.yaml: warm standby at this share of the smallest number of pods")

    def v(self, name):
        return self.inputs[name][0]

    def prices(self):
        """{item: {cell: (first, second, second_assumed)}}"""
        out = {}
        for item, p in self.c["prices"]["items"].items():
            out[item] = {c: (p[c][0], p[c][-1], len(p[c]) == 1) for c in CELLS}
        return out

    def services(self):
        """[(name, tier, vcpu per pod, state, {overlay: pods})] for every service that runs as its own pod; state: built, Envoy (sized, not
        our image) or designed (no size yet: the input unbuilt_vcpu_per_pod)."""
        d, rows = self.d, []
        for n, s in d.services.items():
            if s.get("pod_of"):
                continue
            vcpu = sum(cpu(d.services[c]["resources"]["cpu"]) for c in d.containers(n)) if s.get("resources") else self.v("unbuilt_vcpu_per_pod")
            pods = {o: planned_pods(d, n, o) for o in d.overlays()}
            state = "built" if s.get("built") else "Envoy" if s.get("resources") else "designed"
            rows.append((n, s["tier"], vcpu, state, pods))
        return rows

    def floor_vcpu(self, cell):
        return sum(v * p[f"production-{cell}"] for _, _, v, _, p in self.services())

    def nonprod_vcpu(self):
        return sum(v * (p["staging"] + p["development"]) for _, _, v, _, p in self.services())


def cpu(text):
    return float(text[:-1]) / 1000 if str(text).endswith("m") else float(text)


def planned_pods(d, name, overlay):
    """Pods of a service in an overlay; services without an autoscaler yet (not built) follow the same rule as the built ones."""
    s = d.services[name]
    if s.get("autoscale") or d.overlays()[overlay][0] != "production":
        return d.pods(name, overlay)
    env, cell = d.overlays()[overlay]
    floor = 3 if s["tier"] == 1 else 2
    return max(floor, math.ceil(d.min_pods(name) * d.regions["cells"][cell]["share_of_volume"]))


# Each line: key, category, text, quantity formula, price formula, times (hours or 1), and the same in Python.
# Placeholders: {name} inputs, {cell...} values of the block of the cell, {p:item:0|1} price in the first or second region.
LINES = [
    ("nodes_first", "compute", "Kubernetes nodes, production, first region (m7i.2xlarge)",
     "CEILING(({prod_vcpu}+{platform_vcpu_production})/({node_vcpu}*{allocatable}),1)", "{p:node_hour:0}", HOURS),
    ("nodes_second", "compute", "Kubernetes nodes, production, second region (warm standby)",
     "CEILING(({floor_vcpu}*{standby_share}+{platform_vcpu_production})/({node_vcpu}*{allocatable}),1)", "{p:node_hour:1}", HOURS),
    ("nodes_nonprod", "compute", "Kubernetes nodes, staging and development",
     "CEILING(({nonprod_vcpu}+2*{platform_vcpu_nonproduction})/({node_vcpu}*{allocatable}),1)", "{p:node_hour:0}", HOURS),
    ("eks", "compute", "EKS clusters", "{clusters_per_cell}", "{p:eks_cluster_hour:0}", HOURS),
    ("aurora_first", "managed stores", "Aurora PostgreSQL instances, first region (db.r7g.2xlarge)",
     "{aurora_instances}*CEILING({peak}/{aurora_tps_per_set},1)", "{p:aurora_hour:0}", HOURS),
    ("aurora_second", "managed stores", "Aurora PostgreSQL instances, second region",
     "{aurora_secondary_instances}*CEILING({peak}/{aurora_tps_per_set},1)", "{p:aurora_hour:1}", HOURS),
    ("aurora_gb", "storage", "Aurora storage, both regions (GB)", "{tx}*{aurora_kb_per_payment}/1000000*{aurora_days_kept}*2", "{p:aurora_gb_month:0}", "1"),
    ("aurora_io", "managed stores", "Aurora I/O and replicated writes (millions a month)", "{tx}*{days_per_month}*{aurora_io_per_payment}*2/1000000",
     "{p:aurora_io_million:0}", "1"),
    ("cache_features", "managed stores", "ElastiCache Valkey, features, both regions (nodes)",
     "2*2*MAX({cache_min_shards},CEILING({peak}*{cache_ops_per_payment_features}/{cache_ops_per_shard},1))", "{p:cache_node_hour:0}", HOURS),
    ("cache_gateway", "managed stores", "ElastiCache Valkey, gateway limits, both regions (nodes)",
     "2*2*MAX({cache_min_shards},CEILING({peak}*{cache_ops_per_payment_gateway}/{cache_ops_per_shard},1))", "{p:cache_node_hour:0}", HOURS),
    ("msk_first", "managed stores", "MSK brokers, first region (kafka.m7g.xlarge)",
     "MAX({kafka_min_brokers},3*CEILING({mb_s}/(3*{kafka_mb_s_per_broker}),1))", "{p:msk_broker_hour:0}", HOURS),
    ("msk_second", "managed stores", "MSK brokers, second region (MirrorMaker 2 target)",
     "MAX({kafka_min_brokers},3*CEILING({mb_s}/(3*{kafka_mb_s_per_broker}),1))", "{p:msk_broker_hour:1}", HOURS),
    ("msk_gb", "storage", "MSK broker storage, both regions (GB)", "{kafka_broker_tb_at_design}*{design_ratio}*1000*2", "{p:msk_gb_month:0}", "1"),
    ("msk_tier", "storage", "MSK tiered storage of fraud.audit.events after the years kept (GB)",
     "{kafka_audit_tb_per_year_at_design}*{design_ratio}*{kafka_audit_years}*1000", "{p:msk_tier_gb_month:0}", "1"),
    ("neo4j_nodes", "compute", "Neo4j cluster nodes, first region (r7i.2xlarge)", "{neo4j_nodes}", "{p:memory_node_hour:0}", HOURS),
    ("neo4j_licence", "licences", "Neo4j Enterprise licence (a month)", "1", "{neo4j_licence_year}/12", "1"),
    ("search_nodes", "compute", "Elasticsearch nodes for logs and traces, both regions (r7i.2xlarge)", "{search_nodes}*2", "{p:memory_node_hour:0}", HOURS),
    ("search_gb", "storage", "Elasticsearch disks, both regions (GB)", "({log_gb_kept_at_volume}+{trace_gb_kept_at_volume})*{now_ratio}*{search_replicas}*2",
     "{ebs_gb_month}", "1"),
    ("timescale_node", "compute", "TimescaleDB node for analytics (r7i.xlarge)", "{timescale_nodes}", "{p:small_node_hour:0}", HOURS),
    ("timescale_gb", "storage", "TimescaleDB disk (GB)", "{timescale_gb}", "{ebs_gb_month}", "1"),
    ("audit_hot", "storage", "Audit archive, S3 Standard, both regions (GB)", "{audit_tb_at_design_hot}*{design_ratio}*1000*2", "{p:s3_gb_month:0}", "1"),
    ("audit_warm", "storage", "Audit archive, Glacier Instant Retrieval, both regions (GB)", "{audit_tb_at_design_warm}*{design_ratio}*1000*2", "{p:s3_ir_gb_month:0}", "1"),
    ("audit_cold", "storage", "Audit archive, Glacier Flexible Retrieval, both regions (GB)", "{audit_tb_at_design_cold}*{design_ratio}*1000*2", "{p:s3_cold_gb_month:0}", "1"),
    ("replication", "network", "Replication to the second region: Kafka, Aurora, Valkey (GB a month)",
     "({mirrored_gb_per_day_at_design}*{design_ratio}+{tx}*({aurora_kb_per_payment}+{cache_kb_replicated_per_payment})/1000000)*{days_per_month}",
     "{p:transfer_gb:0}", "1"),
    ("audit_replication", "network", "S3 replication of the audit archive with RTC (GB a month)",
     "({audit_tb_at_design_hot}+{audit_tb_at_design_warm}+{audit_tb_at_design_cold})*{design_ratio}*1000/84", "{p:transfer_gb:0}+{s3_rtc_gb}", "1"),
    ("edge", "network", "Load balancers and NAT, production regions", "2", "{edge_month}", "1"),
    ("dns", "network", "Route 53 health checks", "2", "{p:health_check_month:0}", "1"),
]
CATEGORIES = ("compute", "managed stores", "storage", "network", "licences", "support")


def py(text, env):
    """Evaluates a line formula in Python: the second, independent computation of the same model."""
    expr = text.replace("CEILING(", "_ceil(").replace("MAX(", "max(")
    for key in sorted(env, key=len, reverse=True):
        expr = expr.replace("{" + key + "}", repr(env[key]))
    assert "{" not in expr, expr
    return eval(expr, {"_ceil": lambda x, s: math.ceil(x / s - 1e-12) * s, "max": max})  # noqa: S307 - our own formulas


def block_values(m, cell, scale):
    """The helper values of a block of the Model sheet, in Python."""
    v = m.v
    tx = v("transactions_per_day") * scale * v(f"share_{cell}")
    peak = tx / 86400 * v("peak_to_average")
    demand = peak * v("vcpu_ms_per_payment") / 1000 / v("target_utilisation")
    floor = m.floor_vcpu(cell)
    return {"tx": tx, "peak": peak, "demand_vcpu": demand, "floor_vcpu": floor, "prod_vcpu": max(floor, demand), "nonprod_vcpu": m.nonprod_vcpu(),
            "mb_s": peak * v("kafka_mb_s_per_tps"), "design_ratio": tx / v("design_transactions_per_day"), "now_ratio": tx / v("transactions_per_day")}


def expected(m):
    """{(cell, scenario): {line key: monthly USD, ..., 'total'}} and the derived results, computed in Python."""
    prices = m.prices()
    env0 = {k: x[0] for k, x in m.inputs.items()}
    env0["days_per_month"] = m.v("days_per_month")
    out = {}
    for cell in CELLS:
        for sc in SCENARIOS:
            env = {**env0, **block_values(m, cell, m.c["volume"]["scenarios"][sc])}
            for item, p in prices.items():
                env[f"p:{item}:0"], env[f"p:{item}:1"] = p[cell][0], p[cell][1]
            row, sub = {}, 0.0
            for key, cat, _, q, price, times in LINES:
                cost = py(q, env) * py(price, env) * (py(times, env) if times != "1" else 1)
                row[key] = cost
                sub += cost
            row["support"] = sub * m.v("support_share")
            row["total"] = sub + row["support"]
            row["categories"] = {c: sum(row[k] for k, cat, *_ in LINES if cat == c) for c in CATEGORIES if c != "support"}
            row["categories"]["support"] = row["support"]
            row["tx"] = env["tx"]
            out[(cell, sc)] = row
    res = {"lines": out}
    for sc in SCENARIOS:
        total = sum(out[(c, sc)]["total"] for c in CELLS)
        payments = m.v("transactions_per_day") * m.c["volume"]["scenarios"][sc] * m.v("days_per_month")
        res[sc] = {"total": total, "payments": payments, "per_payment": total / payments}
    for sc in SCENARIOS:
        res[sc]["cost_ratio"] = res[sc]["total"] / res["1x"]["total"]
    res["legacy_month"] = m.v("oracle_year_usd") / 12 + m.v("datacentre_month_usd") + m.v("operations_month_usd")
    res["legacy_per_payment"] = res["legacy_month"] / res["1x"]["payments"]
    fx = m.v("fx_inr_per_usd")
    run_year = 12 * res["1x"]["total"] + m.v("run_engineers") * m.v("engineer_year_usd") + 12 * m.v("data_feeds_month_usd")
    legacy_year = 12 * res["legacy_month"]
    build = m.v("engineers") * m.v("engineer_year_usd") * m.v("build_months") / 12 + res["1x"]["total"] * m.v("build_months")
    res["roi"] = {"run_year": run_year, "legacy_year": legacy_year, "build": build, "cases": {}}
    for case in ("conservative", "base", "optimistic"):
        avoided = (m.v("loss_per_quarter_now_crore") - m.v(f"loss_after_crore_{case}")) * 4 * 1e7 / fx
        net = avoided + legacy_year - run_year
        res["roi"]["cases"][case] = {"avoided": avoided, "net": net, "payback_months": build / (net / 12) if net > 0 else None}
    res["roi"]["fp_saving"] = m.v("transactions_per_day") * 365 * (m.v("fp_rate_now") - m.v("fp_rate_after")) * m.v("cost_per_false_positive_inr") / fx
    res["vendor"] = {sc: m.v("vendor_fee_per_payment_usd") * res[sc]["payments"] for sc in SCENARIOS}
    res["own"] = {sc: res[sc]["total"] + m.v("run_engineers") * m.v("engineer_year_usd") / 12 + m.v("data_feeds_month_usd") for sc in SCENARIOS}
    return res


# ------------------------------------------------------------------ the workbook
def workbook(m):
    b = Book()
    readme = b.sheet("Read me", [110])
    summary = b.sheet("Summary", [46, 16, 16, 16, 60])
    inputs = b.sheet("Inputs", [40, 16, 12, 90])
    prices_ws = b.sheet("Prices", [62, 13, 13, 13, 13, 13, 13, 50])
    pods_ws = b.sheet("Pods", [24, 7, 10, 9, 13, 13, 13, 10, 12])
    model = b.sheet("Model", [62, 16, 14, 14, 14, 14, 14, 14])
    roi = b.sheet("ROI", [58, 16, 16, 16, 60])
    bvb = b.sheet("Build vs buy", [44, 22, 40, 80])

    # Inputs
    header(inputs, 1, ["Input", "Value", "Label", "Why, source"])
    row = 2
    for name, (value, label, why) in m.inputs.items():
        key = any(name.startswith(k) for k in ("vcpu_ms", "neo4j_licence", "loss_after", "oracle", "datacentre", "vendor_fee", "engineer_year"))
        put(inputs, row, 1, name.replace("_", " "))
        fmt = PCT if name.startswith(("share_", "fp_rate", "support_share", "standby_share", "target_util", "allocatable")) else None
        if name.startswith("share_"):
            put(inputs, row, 2, b.f("{weight_" + name[6:] + "}/(" + "+".join("{weight_" + c + "}" for c in CELLS) + ")", inputs), fmt=fmt)
        else:
            put(inputs, row, 2, value, fmt=fmt, color=BLUE, fill=KEY if key else None)
        put(inputs, row, 3, label)
        put(inputs, row, 4, why, wrap=True)
        b.name(name, inputs, row, 2)
        row += 1
    put(inputs, row + 1, 1, "Blue: an input; yellow: one that moves the result most. Change a value here, never in another sheet.", wrap=True)

    # Prices
    header(prices_ws, 1, ["Price (USD)", "India 1st", "India 2nd", "Singapore 1st", "Singapore 2nd", "EU 1st", "EU 2nd", "Note"])
    regions = m.c["prices"]["regions"]
    put(prices_ws, 2, 1, "Region")
    for i, c in enumerate(CELLS):
        put(prices_ws, 2, 2 + 2 * i, regions[c][0])
        put(prices_ws, 2, 3 + 2 * i, regions[c][1])
    row = 3
    for item, p in m.prices().items():
        put(prices_ws, row, 1, m.c["prices"]["items"][item]["what"], wrap=True)
        for i, c in enumerate(CELLS):
            first, second, assumed = p[c]
            col = 2 + 2 * i
            put(prices_ws, row, col, first, color=BLUE, fmt="0.0000")
            if assumed:
                put(prices_ws, row, col + 1, f"={get_column_letter(col)}{row}", fmt="0.0000", comment="ASSUMED equal to the first region: not downloaded")
            else:
                put(prices_ws, row, col + 1, second, color=BLUE, fmt="0.0000")
            b.name(f"p:{item}:{c}:0", prices_ws, row, col)
            b.name(f"p:{item}:{c}:1", prices_ws, row, col + 1)
        put(prices_ws, row, 8, "second region ASSUMED = first" if any(p[c][2] for c in CELLS) else "both regions from the price list")
        row += 1
    put(prices_ws, row + 1, 1, f"Source: {m.c['prices']['source']}. {m.c['prices']['note']}", wrap=True)

    # Pods
    header(pods_ws, 1, ["Service", "Tier", "vCPU per pod", "Built", "Prod India", "Prod Singapore", "Prod EU", "Staging", "Development"])
    rows = m.services()
    for i, (n, tier, vcpu, state, pods) in enumerate(rows, 2):
        put(pods_ws, i, 1, n)
        put(pods_ws, i, 2, tier)
        if state == "designed":
            put(pods_ws, i, 3, b.f("{unbuilt_vcpu_per_pod}", pods_ws), color=GREEN, fmt="0.00")
        else:
            put(pods_ws, i, 3, vcpu, color=BLUE, fmt="0.00")
        put(pods_ws, i, 4, state)
        for j, o in enumerate(("production-india", "production-singapore", "production-eu", "staging", "development")):
            put(pods_ws, i, 5 + j, pods[o], color=BLUE)
    last = len(rows) + 1
    t = last + 2
    put(pods_ws, t, 1, "vCPU requested", bold=True)
    for j, c in enumerate(CELLS):
        col = get_column_letter(5 + j)
        put(pods_ws, t, 5 + j, f"=SUMPRODUCT($C$2:$C${last},{col}2:{col}{last})", fmt="0.00")
        b.name(f"floor_vcpu:{c}", pods_ws, t, 5 + j)
    put(pods_ws, t, 8, f"=SUMPRODUCT($C$2:$C${last},H2:H{last})", fmt="0.00")
    put(pods_ws, t, 9, f"=SUMPRODUCT($C$2:$C${last},I2:I{last})", fmt="0.00")
    put(pods_ws, t + 1, 1, "Staging and development vCPU, per cell")
    put(pods_ws, t + 1, 8, f"=H{t}+I{t}", fmt="0.00")
    b.name("nonprod_vcpu", pods_ws, t + 1, 8)
    put(pods_ws, t + 3, 1, "Pods: services.yaml and mesh.yaml (Day 10), production per cell as the overlays. vCPU of built services: requests of their containers "
        "(the api-gateway pod includes gateway-guard); designed services: the input unbuilt vcpu per pod.", wrap=True)

    # Model
    header(model, 1, ["Line", "Category", "Price (USD)", "Times", "1x quantity", "1x USD a month", "3x quantity", "3x USD a month"])
    model.cell(row=1, column=9, value="10x quantity").font = Font(name=FONT, bold=True, size=10)
    model.cell(row=1, column=10, value="10x USD a month").font = Font(name=FONT, bold=True, size=10)
    model.column_dimensions["I"].width = 14
    model.column_dimensions["J"].width = 14
    put(model, 2, 1, "Scale of the payments of 2.4 million a day [PDF p.18]")
    for i, sc in enumerate(SCENARIOS):
        put(model, 2, 5 + 2 * i, m.c["volume"]["scenarios"][sc], color=BLUE)
        b.name(f"scale:{sc}", model, 2, 5 + 2 * i)
    row = 4
    totals = {}
    line_rows = {}
    for cell in CELLS:
        put(model, row, 1, f"Cell {cell}", bold=True)
        row += 1
        helpers = [("tx", "Payments a day in the cell", "{transactions_per_day}*{scale}*{share_" + cell + "}", NUM),
                   ("peak", "Peak payments a second", "{tx}/86400*{peak_to_average}", NUM),
                   ("demand_vcpu", "vCPU the peak needs", "{peak}*{vcpu_ms_per_payment}/1000/{target_utilisation}", NUM2),
                   ("prod_vcpu", "vCPU of the production pods (at least the smallest number of pods)", "MAX({floor_vcpu},{demand_vcpu})", NUM2),
                   ("mb_s", "Kafka MB/s produced at the peak", "{peak}*{kafka_mb_s_per_tps}", NUM2),
                   ("design_ratio", "Share of the Day 4 sizing volume", "{tx}/{design_transactions_per_day}", "0.0000"),
                   ("now_ratio", "Share of today's 2.4 million a day", "{tx}/{transactions_per_day}", "0.0000")]
        local = {}
        for key, text, formula, fmt in helpers:
            put(model, row, 1, text)
            for i, sc in enumerate(SCENARIOS):
                col = 5 + 2 * i
                f = formula.replace("{scale}", "{scale:" + sc + "}").replace("{floor_vcpu}", "{floor_vcpu:" + cell + "}")
                for k2, r2 in local.items():
                    f = f.replace("{" + k2 + "}", f"{get_column_letter(col)}{r2}")
                put(model, row, col, b.f(f, model), fmt=fmt)
            local[key] = row
            row += 1
        first = row
        for key, cat, text, q, price, times in LINES:
            put(model, row, 1, text)
            put(model, row, 2, cat)
            pf = price
            for item in m.prices():
                pf = pf.replace("{p:" + item + ":0}", "{p:" + item + ":" + cell + ":0}").replace("{p:" + item + ":1}", "{p:" + item + ":" + cell + ":1}")
            put(model, row, 3, b.f(pf, model), fmt="0.0000", color=GREEN)
            put(model, row, 4, b.f(times, model) if times != "1" else 1, fmt="0.0")
            for i, sc in enumerate(SCENARIOS):
                col = 5 + 2 * i
                f = q.replace("{floor_vcpu}", "{floor_vcpu:" + cell + "}")
                for k2, r2 in local.items():
                    f = f.replace("{" + k2 + "}", f"{get_column_letter(col)}{r2}")
                put(model, row, col, b.f(f, model), fmt=NUM2)
                put(model, row, col + 1, f"={get_column_letter(col)}{row}*$C{row}*$D{row}", fmt=USD)
            line_rows[(cell, key)] = row
            row += 1
        put(model, row, 1, "Support and tools")
        put(model, row, 2, "support")
        for i, sc in enumerate(SCENARIOS):
            col = 6 + 2 * i
            L = get_column_letter(col)
            put(model, row, col, b.f(f"SUM({L}{first}:{L}{row - 1})*" + "{support_share}", model), fmt=USD)
        row += 1
        put(model, row, 1, f"Total {cell}, USD a month", bold=True)
        for i, sc in enumerate(SCENARIOS):
            col = 6 + 2 * i
            L = get_column_letter(col)
            put(model, row, col, f"=SUM({L}{first}:{L}{row - 1})", fmt=USD, bold=True)
            b.name(f"total:{cell}:{sc}", model, row, col)
            totals[(cell, sc)] = (first, row - 1)
        row += 2
    put(model, row, 1, "Quantities use the Inputs and Pods sheets; prices the Prices sheet (green). Times: hours a month for hourly prices.", wrap=True)
    last_model_row = row

    # Summary
    header(summary, 1, ["Monthly cost (USD)", "1x", "3x", "10x", "Note"])
    r = 2
    for cell in CELLS:
        put(summary, r, 1, f"Cell {cell}")
        for i, sc in enumerate(SCENARIOS):
            put(summary, r, 2 + i, b.f("{total:" + cell + ":" + sc + "}", summary), fmt=USD, color=GREEN)
        r += 1
    put(summary, r, 1, "Total", bold=True)
    for i in range(3):
        L = get_column_letter(2 + i)
        put(summary, r, 2 + i, f"=SUM({L}2:{L}{r - 1})", fmt=USD, bold=True)
        b.name(f"sum_total:{SCENARIOS[i]}", summary, r, 2 + i)
    total_row = r
    r += 1
    put(summary, r, 1, "Payments a month")
    for i, sc in enumerate(SCENARIOS):
        put(summary, r, 2 + i, b.f("{transactions_per_day}*{scale:" + sc + "}*{days_per_month}", summary), fmt=NUM)
        b.name(f"payments:{sc}", summary, r, 2 + i)
    pay_row = r
    r += 1
    put(summary, r, 1, "Cost per payment (USD)", bold=True)
    for i in range(3):
        L = get_column_letter(2 + i)
        put(summary, r, 2 + i, f"={L}{total_row}/{L}{pay_row}", fmt=USD_FINE, bold=True)
    put(summary, r, 5, "the cost-per-transaction metric of p.21")
    r += 1
    put(summary, r, 1, "Cost per 1,000 payments (INR)")
    for i in range(3):
        L = get_column_letter(2 + i)
        put(summary, r, 2 + i, b.f(f"{L}{total_row}/{L}{pay_row}*1000*" + "{fx_inr_per_usd}", summary), fmt=NUM2)
    r += 1
    put(summary, r, 1, "Cost compared with 1x")
    for i in range(3):
        L = get_column_letter(2 + i)
        put(summary, r, 2 + i, f"={L}{total_row}/$B${total_row}", fmt='0.00"x"')
    put(summary, r, 5, "volume grows 3x and 10x: below that is sub-linear (p.19)")
    r += 2
    put(summary, r, 1, "Cost by category, USD a month", bold=True)
    r += 1
    for cat in CATEGORIES:
        put(summary, r, 1, cat)
        for i, sc in enumerate(SCENARIOS):
            col = 6 + 2 * i
            L = get_column_letter(col)
            put(summary, r, 2 + i, f"=SUMIF('Model'!$B$1:$B${last_model_row},\"{cat}\",'Model'!{L}$1:{L}${last_model_row})", fmt=USD, color=GREEN)
        r += 1
    r += 1
    put(summary, r, 1, "Legacy monolith, USD a month (ASSUMED)", bold=True)
    put(summary, r, 2, b.f("{oracle_year_usd}/12+{datacentre_month_usd}+{operations_month_usd}", summary), fmt=USD)
    put(summary, r, 5, "the brief gives no cost of the legacy system: replace with finance figures")
    legacy_row = r
    b.name("legacy_month", summary, r, 2)
    r += 1
    put(summary, r, 1, "Legacy cost per payment (USD)")
    put(summary, r, 2, f"=B{legacy_row}/B{pay_row}", fmt=USD_FINE)
    r += 2
    put(summary, r, 1, "Payback in months, base case (ROI sheet)", bold=True)
    summary_roi_row = r
    r += 1

    # ROI
    header(roi, 1, ["Item", "Conservative", "Base", "Optimistic", "Note"])
    put(roi, 2, 1, "Fraud loss now, crore INR a quarter [PDF p.19]")
    for i in range(3):
        put(roi, 2, 2 + i, b.f("{loss_per_quarter_now_crore}", roi), color=GREEN)
    put(roi, 3, 1, "Fraud loss with the platform, crore INR a quarter (ASSUMED)")
    for i, case in enumerate(("conservative", "base", "optimistic")):
        put(roi, 3, 2 + i, b.f("{loss_after_crore_" + case + "}", roi), color=GREEN)
    put(roi, 3, 5, "no measured detection rate exists; the backtests are SIMULATED")
    put(roi, 4, 1, "Fraud loss avoided, USD a year")
    for i in range(3):
        L = get_column_letter(2 + i)
        put(roi, 4, 2 + i, b.f(f"({L}2-{L}3)*4*10000000/" + "{fx_inr_per_usd}", roi), fmt=USD)
    put(roi, 5, 1, "Legacy cost no longer paid, USD a year")
    put(roi, 6, 1, "Running the platform, USD a year (1x infrastructure, run team, data feeds)")
    put(roi, 7, 1, "Net benefit, USD a year", bold=True)
    put(roi, 8, 1, "One-off: team during the migration and the platform running beside the legacy, USD")
    put(roi, 9, 1, "Payback, months", bold=True)
    for i in range(3):
        L = get_column_letter(2 + i)
        put(roi, 5, 2 + i, b.f("{legacy_month}*12", roi), fmt=USD, color=GREEN)
        put(roi, 6, 2 + i, b.f("12*{sum_total:1x}+{run_engineers}*{engineer_year_usd}+12*{data_feeds_month_usd}", roi), fmt=USD)
        put(roi, 7, 2 + i, f"={L}4+{L}5-{L}6", fmt=USD, bold=True)
        put(roi, 8, 2 + i, b.f("{engineers}*{engineer_year_usd}*{build_months}/12+{sum_total:1x}*{build_months}", roi), fmt=USD)
        put(roi, 9, 2 + i, f'=IF({L}7>0,{L}8/({L}7/12),"no payback")', fmt="0.0", bold=True)
    put(roi, 11, 1, "Not counted: fewer false positives, USD a year")
    put(roi, 11, 3, b.f("{transactions_per_day}*365*({fp_rate_now}-{fp_rate_after})*{cost_per_false_positive_inr}/{fx_inr_per_usd}", roi), fmt=USD)
    put(roi, 11, 5, "2.1% to 0.3% [PDF p.19] at an ASSUMED cost per genuine payment stopped", wrap=True)
    put(roi, 13, 1, "The benefit is the fraud loss avoided. It rests on the yellow inputs on the Inputs sheet; change them there.", wrap=True)
    put(summary, summary_roi_row, 2, "='ROI'!C9", fmt="0.0", color=GREEN)
    put(summary, summary_roi_row, 5, "months from the cut-over until the one-off cost is earned back")
    put(summary, summary_roi_row + 1, 1, "Net benefit, USD a year (base case)")
    put(summary, summary_roi_row + 1, 2, "='ROI'!C7", fmt=USD, color=GREEN)

    # Build vs buy
    header(bvb, 1, ["Part", "Choice", "How", "Why"])
    r = 2
    for x in m.c["build_vs_buy"]["decisions"]:
        for i, k in enumerate(("part", "choice", "how", "why")):
            put(bvb, r, 1 + i, x[k], wrap=True)
        r += 1
    r += 1
    put(bvb, r, 1, "Whole platform, USD a month", bold=True)
    put(bvb, r, 2, "1x", bold=True)
    put(bvb, r, 3, "3x", bold=True)
    put(bvb, r, 4, "10x", bold=True)
    r += 1
    put(bvb, r, 1, "Vendor at a fee per payment (ASSUMED)")
    for i, sc in enumerate(SCENARIOS):
        put(bvb, r, 2 + i, b.f("{vendor_fee_per_payment_usd}*{payments:" + sc + "}", bvb), fmt=USD)
    r += 1
    put(bvb, r, 1, "This design: infrastructure, run team, data feeds")
    for i, sc in enumerate(SCENARIOS):
        put(bvb, r, 2 + i, b.f("{sum_total:" + sc + "}+{run_engineers}*{engineer_year_usd}/12+{data_feeds_month_usd}", bvb), fmt=USD)
    r += 1
    put(bvb, r, 1, "Fee per payment at which both cost the same (USD)")
    for i, sc in enumerate(SCENARIOS):
        L = get_column_letter(2 + i)
        put(bvb, r, 2 + i, b.f(f"{L}{r - 1}/" + "{payments:" + sc + "}", bvb), fmt=USD_FINE)
    r += 2
    put(bvb, r, 1, "A vendor still needs the issuer's integration, rules and case work, and its models learn from many issuers; this design keeps the "
        "decision logic, the data and the audit trail with the issuer (RBI storage, ADR-019).", wrap=True)

    # Read me
    lines = ["Cost model of the fraud platform (brief p.19 CFO lens, p.21 Cost Optimizer). Generated by samples/delivery/cost_model.py from "
             "configs/delivery/cost.yaml; recalculated and checked against a second computation by cost_model_test.py. Do not edit by hand: change the source.",
             "",
             "Sheets: Summary (monthly cost per cell and scale, cost per payment, legacy, payback), Inputs (every assumption, with its label), Prices "
             "(AWS list prices with source and date), Pods (the smallest number of pods per service and cell), Model (quantity times price per line, "
             "per cell, at 1x, 3x and 10x), ROI, Build vs buy.",
             "",
             "Colours: blue = an input you may change (Inputs, Prices, Pods); yellow fill = the inputs that move the result most; black = a formula; "
             "green = a value taken from another sheet.",
             "",
             "Labels: PDF = from the brief; ESTIMATE = computed from stated inputs; ASSUMED = a choice to replace with a real figure; MEASURED = "
             "measured in this project. Nothing in this model was measured in a cloud account.",
             "",
             "Prices are on-demand list prices: savings plans or reserved capacity would lower compute and stores by roughly a third, which is not "
             "taken. Taxes are not included."]
    for i, t in enumerate(lines, 1):
        if t:
            put(readme, i, 1, t, wrap=True)
    b.wb.calculation = CalcProperties(fullCalcOnLoad=True)  # Excel recalculates on opening; the cached values come from cost_model_test.py
    return b.wb


# ------------------------------------------------------------------ markdown
def usd(x):
    return f"{x:,.0f}"


def markdown(m, res):
    gen = "Generated by [cost_model.py](../../samples/delivery/cost_model.py) from [cost.yaml](../../configs/delivery/cost.yaml). Do not edit."
    fx = m.v("fx_inr_per_usd")
    out = ["# Cost model", "", gen, "",
           "Brief: p.19 (CFO: monthly infrastructure cost, ROI, build vs buy, scaling economics), p.21 (cost per transaction, comparison with the legacy "
           "cost). The workbook [cost-model.xlsx](cost-model.xlsx) holds every figure below as a formula over labelled inputs, so a changed assumption "
           "changes the answer. [cost_model_test.py](../../samples/delivery/cost_model_test.py) recalculates it in LibreOffice and requires it to match a "
           "second computation in Python.", "",
           "Nothing here was measured in a cloud account. Prices are AWS on-demand list prices (MEASURED as published, 2026-12-07); quantities are "
           "ESTIMATEs and ASSUMED inputs, each named on the Inputs sheet.", "",
           "## Monthly cost", ""]
    rows = [(f"Cell {c}", *(usd(res["lines"][(c, sc)]["total"]) for sc in SCENARIOS)) for c in CELLS]
    rows.append(("**Total USD a month**", *(f"**{usd(res[sc]['total'])}**" for sc in SCENARIOS)))
    rows.append(("Payments a month", *(f"{res[sc]['payments'] / 1e6:,.1f} million" for sc in SCENARIOS)))
    rows.append(("**Cost per payment, USD**", *(f"**{res[sc]['per_payment']:.5f}**" for sc in SCENARIOS)))
    rows.append(("Cost per 1,000 payments, INR", *(f"{res[sc]['per_payment'] * 1000 * fx:,.2f}" for sc in SCENARIOS)))
    rows.append(("Cost compared with 1x", *(f"{res[sc]['cost_ratio']:.2f}x" for sc in SCENARIOS)))
    out += table(["", "1x (2.4M a day)", "3x", "10x"], rows)
    r1, r10 = res["1x"], res["10x"]
    out += ["", f"**Scaling is sub-linear** (p.19): 10 times the payments cost {r10['cost_ratio']:.1f} times as much, and a payment costs "
            f"{r10['per_payment'] / r1['per_payment'] * 100:.0f}% of today's. Most of the bill at 1x is the fixed floor that availability needs: "
            "three zones, a warm second region, the smallest number of pods of Day 10, a Neo4j cluster. Compute starts to follow the volume only above "
            "about 3x; storage follows it from the first payment.", "",
            "## By category (1x)", ""]
    cats = {c: sum(res["lines"][(cell, "1x")]["categories"][c] for cell in CELLS) for c in CATEGORIES}
    out += table(["Category", "USD a month", "Share"], [(c, usd(v), f"{v / r1['total'] * 100:.0f}%") for c, v in cats.items()])
    biggest = sorted(((res["lines"][("india", "1x")][k], t) for k, _, t, *_ in LINES), reverse=True)[:5]
    out += ["", "Largest lines in the India cell at 1x: " + "; ".join(f"{t} {usd(v)}" for v, t in biggest) + ".", "",
            "## Compared with the legacy system", "",
            f"The brief gives no cost of the monolith. With ASSUMED Oracle licences and support of {usd(m.v('oracle_year_usd'))} a year, "
            f"{usd(m.v('datacentre_month_usd'))} a month of co-location and {usd(m.v('operations_month_usd'))} of operations, it costs "
            f"{usd(res['legacy_month'])} a month, or {res['legacy_per_payment']:.5f} USD a payment. The new platform costs "
            f"{r1['total'] / res['legacy_month']:.1f} times as much at today's volume, for three cells, a second region per cell and real-time "
            "decisions, none of which the monolith has. The comparison that matters is with the fraud loss below.", "",
            "## Return", ""]
    roi = res["roi"]
    rows = []
    for case, x in roi["cases"].items():
        loss = m.v(f"loss_after_crore_{case}")
        rows.append((case, f"53 to {loss} crore", usd(x["avoided"]), usd(x["net"]), f"{x['payback_months']:.1f}" if x["payback_months"] else "none"))
    out += table(["Case", "Loss a quarter", "Loss avoided, USD a year", "Net benefit, USD a year", "Payback, months"], rows)
    out += ["", f"Net benefit = loss avoided + legacy cost no longer paid ({usd(roi['legacy_year'])}) - running the platform ({usd(roi['run_year'])}: "
            f"infrastructure at 1x, {m.v('run_engineers')} engineers, data feeds). One-off: {usd(roi['build'])} for {m.v('engineers')} engineers over "
            f"{m.v('build_months')} months and the new platform running beside the monolith during the migration (the double running of migration.md).", "",
            f"Losses went from 12 to 53 crore INR a quarter [PDF p.19]. The cases assume the platform takes them to 30, 18 or 12 crore (ASSUMED). Even the "
            "conservative case pays back within the first year after the cut-over (the months count from the day the platform decides for all cards), so the decision does not hinge on the exact detection rate, which no one can know "
            "before the shadow phase measures it (migration.md phase 2).", "",
            f"Not counted: fewer false positives (2.1% to 0.3% [PDF p.19]) would save about {usd(roi['fp_saving'])} USD a year at an ASSUMED "
            f"{m.v('cost_per_false_positive_inr')} INR per genuine payment stopped.", "",
            "## What moves the answer", ""]
    out += table(["Input", "Change", "Total at 1x, USD a month", "Total at 10x, USD a month", "Payback, base, months"], sensitivity(m))
    out += ["", "CPU per payment and the peak move nothing at 1x: the smallest number of pods already covers the peak. They matter at 10x."]
    out += ["", "## Build vs buy", ""]
    out += table(["Part", "Choice", "How", "Why"], [(x["part"], x["choice"], x["how"], x["why"]) for x in m.c["build_vs_buy"]["decisions"]])
    fee = m.v("vendor_fee_per_payment_usd")
    out += ["", f"Whole platform from a vendor at an ASSUMED {fee} USD a payment: {usd(res['vendor']['1x'])} a month at 1x, "
            f"{usd(res['vendor']['10x'])} at 10x. This design with its run team and data feeds: {usd(res['own']['1x'])} and {usd(res['own']['10x'])}. "
            f"The fees break even at {res['own']['1x'] / res['1x']['payments']:.4f} USD a payment today and {res['own']['10x'] / res['10x']['payments']:.4f} "
            "at 10x: a vendor is cheaper only at today's volume and only if it can be had below that fee; it also cannot keep the data and the decision "
            "logic in the cell (ADR-019).", "",
            "## Method and limits", "",
            "- Compute: the larger of the smallest number of pods (Day 10, per cell) and the CPU the peak needs, at the autoscaler's 60% target, on "
            "m7i.2xlarge nodes with 85% allocatable, plus the add-ons of each cluster. A warm second region at half the pods; staging and development "
            "per cell.",
            "- Stores scale in steps: Aurora sets per 2,000 TPS, Valkey shards per 80,000 operations a second, MSK brokers in threes per 100 MB/s.",
            "- Storage follows the Day 4 sizes (Kafka, outbox, audit) and Day 13 (logs, traces). The audit archive is priced at its full 7 years; the "
            f"Kafka audit topic after {m.v('kafka_audit_years')} years of the Day 4 design (kept forever). Kept one year instead, the tiered storage "
            f"would cost {usd(tier_cost(m, 1))} instead of {usd(tier_cost(m, m.v('kafka_audit_years')))} USD a month at 1x: the WORM archive, "
            "not Kafka, is the record (ADR-009), so the topic need not keep everything forever. Proposed, not decided.",
            "- On-demand prices: a savings plan for the steady floor would lower compute and stores; not taken, so the totals are an upper bound.",
            "- Not included: taxes, people other than engineers, the vendor data contracts beyond the ASSUMED amount, the cost of an incident.", "",
            "Sources: AWS price list files (https://pricing.us-east-1.amazonaws.com), publication 2026-12-07; MSK sizing "
            "(https://aws.amazon.com/blogs/big-data/best-practices-for-right-sizing-your-apache-kafka-clusters-to-optimize-performance-and-cost/).", ""]
    return "\n".join(out)


def table(headers, rows):
    out = ["| " + " | ".join(headers) + " |", "|" + "|".join("---" for _ in headers) + "|"]
    return out + ["| " + " | ".join(str(c) for c in r) + " |" for r in rows]


def tier_cost(m, years):
    total = 0
    for cell in CELLS:
        ratio = block_values(m, cell, 1)["design_ratio"]
        total += m.v("kafka_audit_tb_per_year_at_design") * ratio * years * 1000 * m.prices()["msk_tier_gb_month"][cell][0]
    return total * (1 + m.v("support_share"))


def sensitivity(m):
    base = expected(m)
    rows = [("(as in the inputs)", "", usd(base["1x"]["total"]), usd(base["10x"]["total"]), f"{base['roi']['cases']['base']['payback_months']:.1f}")]
    for name, factor in (("neo4j_licence_year", 3), ("vcpu_ms_per_payment", 3), ("peak_to_average", 2), ("loss_after_crore_base", 30 / 18), ("engineer_year_usd", 2)):
        saved = m.inputs[name]
        m.inputs[name] = (saved[0] * factor, *saved[1:])
        try:
            r = expected(m)
        finally:
            m.inputs[name] = saved
        p = r["roi"]["cases"]["base"]["payback_months"]
        rows.append((name.replace("_", " "), f"x {factor:.2f}".rstrip("0").rstrip("."), usd(r["1x"]["total"]), usd(r["10x"]["total"]), f"{p:.1f}" if p else "none"))
    return rows


# ------------------------------------------------------------------ main
def formulas(path_or_wb):
    """{(sheet, cell): value or formula} without cached values, to compare a workbook with the source."""
    wb = load_workbook(path_or_wb) if isinstance(path_or_wb, str) else path_or_wb
    return {(ws.title, c.coordinate): c.value for ws in wb.worksheets for r in ws.iter_rows() for c in r if c.value is not None}


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--check", action="store_true")
    a = p.parse_args()
    m = Model()
    wb = workbook(m)
    md = markdown(m, expected(m))
    if a.check:
        problems = []
        if not os.path.exists(XLSX) or formulas(XLSX) != formulas(wb):
            problems.append(f"{XLSX} differs from configs/delivery/cost.yaml: run cost_model.py and cost_model_test.py")
        if not os.path.exists(MD) or open(MD).read() != md:
            problems.append(f"{MD} differs: run cost_model.py")
        if problems:
            sys.exit("\n".join(problems))
        print("cost model up to date")
        return
    os.makedirs(os.path.dirname(XLSX), exist_ok=True)
    wb.save(XLSX)
    with open(MD, "w") as f:
        f.write(md)
    print(f"wrote {XLSX} and {MD}")


if __name__ == "__main__":
    main()
