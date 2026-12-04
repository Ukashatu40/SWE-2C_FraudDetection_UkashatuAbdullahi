"""Build one coherent example of every event, round-trip it, check the decision arithmetic.

Compiles the schemas to a temp directory, constructs a worked example (a CNP electronics
purchase that lands in manual review), serialises and parses every message, checks that
the RiskDecision is internally consistent, and prints example sizes next to the sizes
assumed in configs/kafka/topics.yaml. Example sizes are MEASURED for these examples only.

Usage: pip install grpcio-tools protobuf pyyaml
       python samples/event-contracts/event_roundtrip.py [--json]
Run from the repository root. Exit code 1 on any failed check.
"""
import datetime as dt
import hashlib
import importlib
import subprocess
import sys
import tempfile
from pathlib import Path

import yaml
from google.protobuf import json_format
from google.protobuf.struct_pb2 import Struct
from google.protobuf.timestamp_pb2 import Timestamp

ROOT = Path("api-specs/protobuf")
out = tempfile.mkdtemp()
files = [str(p) for p in sorted(ROOT.glob("fraud/*/v1/*.proto"))]
subprocess.run([sys.executable, "-m", "grpc_tools.protoc", f"-I{ROOT}", f"--python_out={out}", *files], check=True)
sys.path.insert(0, out)
common = importlib.import_module("fraud.common.v1.common_pb2")
env = importlib.import_module("fraud.events.v1.envelope_pb2")
tx = importlib.import_module("fraud.events.v1.transaction_events_pb2")
det = importlib.import_module("fraud.events.v1.detection_events_pb2")
dec = importlib.import_module("fraud.events.v1.decision_events_pb2")
case = importlib.import_module("fraud.events.v1.case_events_pb2")
note = importlib.import_module("fraud.events.v1.notification_events_pb2")
aud = importlib.import_module("fraud.events.v1.audit_events_pb2")
prof = importlib.import_module("fraud.events.v1.profile_events_pb2")
ref = importlib.import_module("fraud.events.v1.reference_events_pb2")

NOW = dt.datetime(2026, 11, 30, 10, 15, 30, tzinfo=dt.timezone.utc)
ts = lambda d=NOW: Timestamp(seconds=int(d.timestamp()))
CARD = hashlib.sha256(b"example-card-not-a-real-pan").hexdigest()  # example hash only
TXN = "7d2f4c0e-3b1a-4f7e-9c55-1d0a2b3c4d5e"
TRACE = "4bf92f3577b34da6a3ce929d0e0e4736"


def header(event_type, producer, cause=""):
    return env.EventHeader(event_id=hashlib.md5((event_type + TXN).encode()).hexdigest(), event_type=event_type,
                           occurred_at=ts(), producer=producer, producer_version="0.1.0", trace_id=TRACE,
                           correlation_id=TXN, causation_id=cause, market="IN")


core = common.TransactionCore(
    transaction_id=TXN, channel_reference="PSP-88172", card_number_hash=CARD, card_bin="524181", card_last4="4417",
    amount=common.Money(amount_minor=8_500_000, currency="INR"), channel=common.CHANNEL_ECOMMERCE,
    entry_mode=common.ENTRY_MODE_ONLINE,
    merchant=common.MerchantRef(merchant_id="M-90412", name="ExampleElectronics", mcc="5732", country="IN", city="Pune"),
    transaction_time=ts(), received_at=ts(), market="IN", device_fingerprint_hash=hashlib.sha256(b"dev-1").hexdigest())
raw = tx.TransactionEvent(header=header("transaction_received", "transaction-ingestion"), core=core, ip_address="203.0.113.7")
enriched_tx = common.EnrichedTransaction(
    core=core,
    profile=common.ProfileSummary(customer_hash=hashlib.sha256(b"cust-1").hexdigest(), account_hash=hashlib.sha256(b"acct-1").hexdigest(),
                                  risk_tier="STANDARD", home_country="IN", avg_amount_90d_minor=180_000, stddev_amount_90d_minor=140_000,
                                  top_mcc=["5411", "5812", "4121"], usual_hours=[9, 13, 19, 20], card_age_days=410),
    device=common.DeviceEnrichment(fingerprint_match_score=0.05, is_new_device=True, os="Android 14", browser="Chrome"),
    ip=common.IpEnrichment(ip_hash=hashlib.sha256(b"203.0.113.7").hexdigest(), country="NL", city="Amsterdam", is_vpn=True),
    card=common.CardEnrichment(issuer="ShieldPay", network="MASTERCARD", product_type="PLATINUM", issuing_country="IN"))
enriched = tx.EnrichedTransactionEvent(header=header("transaction_enriched", "transaction-ingestion"), transaction=enriched_tx)

rules = [
    det.RuleResult(rule_id="VEL-001", rule_version=3, rule_name="More than 5 transactions in 10 minutes", triggered=True,
                   severity=common.SEVERITY_HIGH, action=det.RULE_ACTION_TYPE_SCORE_ADJUST, score_delta=250,
                   matched_values={"txn_count_10m": "6"}, eval_micros=310),
    det.RuleResult(rule_id="DEV-001", rule_version=2, rule_name="New device with amount far above average", triggered=True,
                   severity=common.SEVERITY_HIGH, action=det.RULE_ACTION_TYPE_STEP_UP_AUTH, score_delta=270,
                   matched_values={"is_new_device": "true", "amount_zscore_90d": "4.8"}, eval_micros=280)]
rule_eval = det.RuleEvaluationResult(header=header("rule_evaluated", "rule-engine"), transaction_id=TXN, card_number_hash=CARD,
                                     rule_set_version="2026-11-29.4", results=rules, rules_evaluated=512, rule_score=520, total_eval_micros=4200)
feats = [det.FeatureContribution(feature_name=n, feature_value=v, contribution=c) for n, v, c in [
    ("amount_zscore_90d", "4.8", 0.21), ("is_new_device", "true", 0.17), ("txn_count_10m", "6", 0.14),
    ("is_vpn", "true", 0.08), ("mcc_first_time", "true", 0.05)]]
ml = det.AnomalyScore(header=header("ml_scored", "anomaly-detection"), transaction_id=TXN, card_number_hash=CARD, ml_score=640,
                      model_scores=[det.ModelScore(model_id="gbt-fraud", model_version="12", model_type="gradient_boosted_trees", score=0.64, role=det.MODEL_ROLE_CHAMPION),
                                    det.ModelScore(model_id="gbt-fraud", model_version="13", model_type="gradient_boosted_trees", score=0.61, role=det.MODEL_ROLE_CHALLENGER)],
                      top_contributions=feats, explanation_method="SHAP", inference_micros=6100)
rels = [det.SuspiciousRelationship(from_type="Card", relationship="SHARED_DEVICE", to_type="Card", to_ref_hash=hashlib.sha256(b"card-fraud-1").hexdigest())]
graph = det.GraphSignals(header=header("graph_signals_computed", "graph-analysis"), transaction_id=TXN, card_number_hash=CARD, graph_score=760,
                         hops_to_known_fraud=2, community_suspicion_score=0.71, community_id="C-4471", centrality_rank=120, new_connections_7d=4,
                         topology_matches=[det.TopologyMatch(template_id="TOPO-SHARED-DEVICE", template_name="Shared device network", match_confidence=0.8)],
                         relationships=rels, graph_as_of=ts(NOW - dt.timedelta(seconds=2)))

W = {"rules": (520, 0.4), "ml": (640, 0.3), "graph": (760, 0.3)}
contribs = [dec.EngineContribution(engine=e, score=W[k][0], weight=W[k][1], weighted_contribution=round(W[k][0] * W[k][1]), available=True)
            for e, k in [(dec.ENGINE_RULES, "rules"), (dec.ENGINE_ML, "ml"), (dec.ENGINE_GRAPH, "graph")]]
score = sum(c.weighted_contribution for c in contribs)
decision = dec.RiskDecision(
    header=header("risk_decision_made", "risk-scoring"), transaction_id=TXN, card_number_hash=CARD, risk_score=score,
    action=common.DECISION_ACTION_MANUAL_REVIEW, strategy=dec.AGGREGATION_STRATEGY_WEIGHTED_LINEAR, contributions=contribs,
    reason_codes=["VELOCITY_BURST", "NEW_DEVICE_HIGH_AMOUNT", "DEVICE_LINKED_TO_FRAUD"], threshold_profile_id="IN-ECOM-PLATINUM-v3",
    market="IN", channel=common.CHANNEL_ECOMMERCE, card_product="PLATINUM", triggered_rules=rules, top_features=feats,
    graph_relationships=rels, hops_to_known_fraud=2, community_suspicion_score=0.71, model_version="12", rule_set_version="2026-11-29.4",
    decision_latency_micros=41_000, decided_at=ts(),
    explanation_text=("Score 628 of 1000, manual review. Weighted linear: rules 520 (weight 0.40), ML 640 (0.30), graph 760 (0.30). "
                      "Rules VEL-001 and DEV-001 triggered. Top ML features: amount_zscore_90d, is_new_device, txn_count_10m. "
                      "The card is two hops from a confirmed-fraud card through a shared device."))
before, after = Struct(), Struct()
before.update({"threshold_profile": "IN-ECOM-PLATINUM-v3", "decline_threshold": 800})
after.update({"threshold_profile": "IN-ECOM-PLATINUM-v4", "decline_threshold": 780})
audit = aud.AuditEvent(header=header("audit_event_recorded", "risk-scoring"), event_type=aud.AUDIT_EVENT_TYPE_THRESHOLD_CHANGE, timestamp=ts(),
                       actor_id="u-2291", actor_role="risk-director", resource_type="threshold_profile", resource_id="IN-ECOM-PLATINUM",
                       action="update", before_state=before, after_state=after, justification="Quarterly calibration", jurisdiction="IN",
                       subject_refs=[], payload_digest=hashlib.sha256(b"canonical-form").digest())
case_ev = case.CaseEvent(header=header("case_created", "case-management"), case_id="CASE-10031", event_type=case.CASE_EVENT_TYPE_CREATED, transaction_id=TXN,
                         card_number_hash=CARD, customer_hash=enriched_tx.profile.customer_hash, priority=case.CASE_PRIORITY_HIGH)
notif = note.NotificationRequest(header=header("notification_requested", "case-management"), notification_id="N-5521", recipient_type=note.RECIPIENT_TYPE_CARDHOLDER,
                                 recipient_ref=enriched_tx.profile.customer_hash, channels=[note.NOTIFICATION_CHANNEL_PUSH, note.NOTIFICATION_CHANNEL_SMS],
                                 template_id="review-pending", locale="en-IN", template_params={"merchant": "ExampleElectronics", "amount": "INR 85,000.00", "card_last4": "4417"},
                                 reason=note.NOTIFICATION_REASON_REVIEW_PENDING, priority=note.NOTIFICATION_PRIORITY_URGENT, transaction_id=TXN, case_id="CASE-10031",
                                 card_number_hash=CARD)
status = note.NotificationStatus(header=header("notification_sent", "notification"), notification_id="N-5521", channel=note.NOTIFICATION_CHANNEL_PUSH,
                                 status=note.DELIVERY_STATUS_DELIVERED, provider="fcm", attempt=1, status_at=ts(), card_number_hash=CARD)
profile_ev = prof.CustomerProfileUpdated(header=header("customer_profile_updated", "customer-profile"), customer_hash=enriched_tx.profile.customer_hash,
                                         profile_version=88, summary=enriched_tx.profile, changed_fields=["top_mcc"])
ref_ev = ref.ReferenceDataUpdated(header=header("reference_data_updated", "reference-data"), list_id="watchlist-ip-botnet", list_type=ref.REFERENCE_LIST_TYPE_WATCHLIST_IP,
                                  version=1042, mode=ref.UPDATE_MODE_DELTA, entries=[ref.ReferenceEntry(key=hashlib.sha256(b"198.51.100.9").hexdigest(), attributes={"source": "feed-a"})],
                                  effective_from=ts())

examples = {
    "TransactionEvent": raw, "EnrichedTransactionEvent": enriched, "RuleEvaluationResult": rule_eval, "AnomalyScore": ml, "GraphSignals": graph,
    "RiskDecision": decision, "CaseEvent": case_ev, "NotificationRequest": notif, "NotificationStatus": status, "AuditEvent": audit,
    "CustomerProfileUpdated": profile_ev, "ReferenceDataUpdated": ref_ev}

errors = []
assumed = {t["record"]: t["size_kb"] for t in yaml.safe_load(open("configs/kafka/topics.yaml"))["topics"]}
print(f"{'record':26} {'example bytes':>13} {'assumed KB':>10}")
for name, msg in examples.items():
    data = msg.SerializeToString()
    back = type(msg)()
    back.ParseFromString(data)
    if back != msg:
        errors.append(f"{name}: round trip mismatch")
    if back.header.trace_id != TRACE:
        errors.append(f"{name}: trace id lost")
    print(f"{name:26} {len(data):13d} {assumed.get(name, float('nan')):10.1f}")

# decision arithmetic and band check
if sum(c.weighted_contribution for c in decision.contributions) != decision.risk_score:
    errors.append("weighted contributions do not sum to the risk score")
bands = [(199, common.DECISION_ACTION_AUTO_APPROVE), (599, common.DECISION_ACTION_STEP_UP_AUTH),
         (799, common.DECISION_ACTION_MANUAL_REVIEW), (1000, common.DECISION_ACTION_AUTO_DECLINE)]
expected = next(a for limit, a in bands if decision.risk_score <= limit)
if decision.action != expected:
    errors.append("action does not match the default score band")
if len(decision.top_features) != 5:
    errors.append("decision must carry exactly 5 top features")
print(f"\nRiskDecision: score {decision.risk_score}, action {common.DecisionAction.Name(decision.action)}")

if "--json" in sys.argv:
    print(json_format.MessageToJson(decision, preserving_proto_field_name=True))
if errors:
    print("FAILED:")
    for e in errors:
        print(" -", e)
    sys.exit(1)
print("All round-trip and decision checks passed.")