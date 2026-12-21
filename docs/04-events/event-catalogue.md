# Event catalogue (generated)

Generated from configs/events/event-model.yaml by samples/event-model/generate_event_docs.py. Do not edit by hand.

## Summary

| Item | Count |
|---|---:|
| Domain events | 117 |
| Commands | 106 |
| Policies | 37 |
| Aggregates | 25 |
| Read models | 6 |
| Events published to Kafka | 35 |
| External systems | 9 |

## Events by stage

### Transaction ingestion and enrichment (8)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| transaction_received | Transaction | transaction-ingestion | SubmitTransaction | fraud.transactions.raw |  | PO-LEGACY-PARALLEL |
| transaction_rejected | Transaction | transaction-ingestion | SubmitTransaction |  |  | terminal: invalid input returned to the client |
| duplicate_submission_replayed | Transaction | transaction-ingestion | SubmitTransaction |  |  | terminal: stored decision returned |
| transaction_enriched | Transaction | transaction-ingestion | EnrichTransaction | fraud.transactions.enriched |  | PO-SHADOW; PO-GRAPH-UPDATE; PO-FEATURES; RM-GEO-HEATMAP |
| enrichment_degraded | Transaction | transaction-ingestion | EnrichTransaction |  |  | terminal: counted in metrics and flagged on the decision |
| transaction_decision_returned | Transaction | transaction-ingestion | ReturnDecision |  |  | terminal: response sent to the channel |
| legacy_transaction_forwarded | LegacyBridge | transaction-ingestion | ForwardToLegacy |  |  | terminal: parallel run during migration |
| legacy_decision_compared | LegacyBridge | transaction-ingestion | CompareWithLegacyDecision |  |  | terminal: mismatch metric for the migration |

### Detection signals (11)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| rule_evaluated | RuleEvaluation | rule-engine | EvaluateRules | fraud.rules.evaluations |  | RM-RULE-EFFECTIVENESS |
| rule_shadow_evaluated | RuleEvaluation | rule-engine | EvaluateShadowRules | fraud.rules.evaluations |  | terminal: shadow results are compared in simulation reports |
| ml_scored | ModelScoring | anomaly-detection | ScoreTransaction | fraud.ml.scores |  | RM-MODEL-PERFORMANCE |
| challenger_scored | ModelScoring | anomaly-detection | ScoreWithChallenger | fraud.ml.scores |  | RM-MODEL-PERFORMANCE |
| graph_updated | FraudGraph | graph-analysis | UpdateGraph |  |  | terminal: graph state change |
| graph_signals_computed | FraudGraph | graph-analysis | AnalyseRelationships | fraud.graph.signals |  | terminal: signals are embedded in the decision; the topic is kept for replay and offline analysis |
| community_scores_refreshed | FraudGraph | graph-analysis | RefreshCommunityScores |  |  | terminal: nightly deep analytics on the read replica |
| fraud_label_applied | FraudGraph | graph-analysis | ApplyFraudLabel |  |  | terminal: label stored on graph nodes |
| realtime_features_updated | FeatureSet | feature-store | UpdateRealtimeFeatures |  |  | terminal: online store write |
| profile_features_refreshed | FeatureSet | feature-store | RefreshProfileFeatures |  |  | terminal: online store write |
| batch_features_loaded | FeatureSet | feature-store | LoadBatchFeatures |  |  | terminal: midnight sync to the online store |

### Risk decision (6)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| risk_decision_made | RiskDecision | risk-scoring | ComputeScore | fraud.decisions | FRAUD_DECISION | PO-ALERT-RAISE; PO-DECLINE-NOTICE; PO-STEPUP; PO-PROFILE-DECISION; PO-DEVICE; RM-FRAUD-STATS; RM-GEO-HEATMAP; audit chain |
| decision_degraded | RiskDecision | risk-scoring | ComputeScore |  |  | terminal: counted and alerted (decision_degraded_total) |
| fraud_alert_raised | RiskDecision | risk-scoring | RaiseFraudAlert | fraud.alerts |  | PO-ALERT-TO-SAGA; RM-RULE-EFFECTIVENESS; RM-CASE-TIMELINE |
| decision_notice_requested | RiskDecision | risk-scoring | RequestDecisionNotice | fraud.notifications |  | PO-NOTIFY-DECISION |
| risk_explanation_accessed | RiskDecision | risk-scoring | ExplainDecision |  | CARDHOLDER_DATA_ACCESS | audit chain |
| threshold_profile_changed | ThresholdProfile | risk-scoring | ChangeThresholdProfile |  | THRESHOLD_CHANGE | audit chain |

### Step-up authentication (4)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| step_up_requested | StepUpChallenge | risk-scoring | RequestStepUp |  |  | terminal: challenge issued through the channel |
| step_up_succeeded | StepUpChallenge | risk-scoring | RecordStepUpResult |  |  | terminal: transaction proceeds at the issuer |
| step_up_failed | StepUpChallenge | risk-scoring | RecordStepUpResult |  |  | PO-STEPUP-FAIL-NOTICE |
| step_up_timed_out | StepUpChallenge | risk-scoring | ExpireStepUp |  |  | PO-STEPUP-FAIL-NOTICE |

### Case management (11)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| case_created | FraudCase | case-management | CreateCase | fraud.cases.events |  | RM-CASE-BACKLOG; RM-CASE-TIMELINE; saga FraudInvestigationSaga |
| case_assigned | FraudCase | case-management | AssignCase | fraud.cases.events |  | RM-CASE-BACKLOG; RM-CASE-TIMELINE; saga FraudInvestigationSaga |
| case_investigation_started | FraudCase | case-management | StartInvestigation | fraud.cases.events |  | RM-CASE-TIMELINE |
| account_status_retrieved | FraudCase | case-management | CheckAccountStatus |  |  | RM-CASE-TIMELINE |
| case_sla_breached | FraudCase | case-management | CheckCaseSla |  |  | PO-ESCALATE |
| case_escalated | FraudCase | case-management | EscalateCase | fraud.cases.events |  | RM-CASE-BACKLOG; RM-CASE-TIMELINE; saga FraudInvestigationSaga |
| case_resolved | FraudCase | case-management | ResolveCase | fraud.cases.events | CASE_ACTION | PO-PROFILE-CASE; PO-GRAPH-LABEL; PO-RULE-LABELS; RM-RULE-EFFECTIVENESS; RM-MODEL-PERFORMANCE; RM-CASE-BACKLOG; RM-CASE-TIMELINE; saga FraudInvestigationSaga; audit chain |
| case_reopened | FraudCase | case-management | ReopenCase | fraud.cases.events |  | RM-CASE-BACKLOG; saga CardBlockingSaga |
| case_notice_requested | FraudCase | case-management | RequestCaseNotice | fraud.notifications |  | PO-NOTIFY-CASE; saga FraudInvestigationSaga and CardBlockingSaga |
| communication_recorded | FraudCase | case-management | RecordCommunication |  |  | terminal: entry added to the case timeline |
| case_cancelled | FraudCase | case-management | CancelCase | fraud.cases.events |  | RM-CASE-BACKLOG; RM-CASE-TIMELINE; saga FraudInvestigationSaga |

### Card actions (12)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| card_freeze_requested | CardAction | case-management | RequestCardFreeze | fraud.cases.events |  | saga FraudInvestigationSaga |
| card_frozen | CardAction | case-management | RecordCardActionResult | fraud.cases.events | CASE_ACTION | RM-CASE-TIMELINE; saga FraudInvestigationSaga; audit chain |
| card_freeze_failed | CardAction | case-management | RecordCardActionResult |  |  | RM-CASE-TIMELINE; saga FraudInvestigationSaga |
| card_unfreeze_requested | CardAction | case-management | RequestCardUnfreeze | fraud.cases.events |  | saga FraudInvestigationSaga |
| card_unfrozen | CardAction | case-management | RecordCardActionResult | fraud.cases.events | CASE_ACTION | RM-CASE-TIMELINE; saga FraudInvestigationSaga; audit chain |
| card_block_requested | CardAction | case-management | RequestCardBlock | fraud.cases.events |  | saga CardBlockingSaga |
| card_blocked | CardAction | case-management | RecordCardActionResult | fraud.cases.events | CASE_ACTION | RM-CASE-TIMELINE; saga CardBlockingSaga; audit chain |
| card_replacement_requested | CardAction | case-management | RequestCardReplacement | fraud.cases.events |  | saga CardBlockingSaga |
| card_replacement_issued | CardAction | case-management | RecordCardActionResult | fraud.cases.events | CASE_ACTION | RM-CASE-TIMELINE; saga CardBlockingSaga; audit chain |
| card_unfreeze_failed | CardAction | case-management | RecordCardActionResult |  |  | RM-CASE-TIMELINE; saga FraudInvestigationSaga |
| card_block_failed | CardAction | case-management | RecordCardActionResult |  |  | RM-CASE-TIMELINE; saga CardBlockingSaga |
| card_replacement_failed | CardAction | case-management | RecordCardActionResult |  |  | RM-CASE-TIMELINE; saga CardBlockingSaga |

### Chargebacks (3)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| chargeback_initiated | Chargeback | case-management | InitiateChargeback | fraud.cases.events | CASE_ACTION | RM-CASE-TIMELINE; saga FraudInvestigationSaga; audit chain |
| chargeback_outcome_received | Chargeback | case-management | RecordChargebackOutcome | fraud.cases.events |  | PO-GRAPH-LABEL-CB; PO-RULE-LABELS; RM-RULE-EFFECTIVENESS; RM-MODEL-PERFORMANCE |
| chargeback_submission_failed | Chargeback | case-management | RecordChargebackOutcome |  |  | RM-CASE-TIMELINE; saga FraudInvestigationSaga |

### Saga lifecycle (9)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| investigation_saga_started | FraudInvestigationSaga | case-management | StartInvestigationSaga |  |  | terminal: saga state |
| investigation_saga_completed | FraudInvestigationSaga | case-management | FinishInvestigationSaga |  |  | terminal: saga state |
| investigation_saga_compensated | FraudInvestigationSaga | case-management | CompensateInvestigationSaga |  | CASE_ACTION | audit chain |
| card_blocking_saga_started | CardBlockingSaga | case-management | StartCardBlockingSaga |  |  | terminal: saga state |
| card_blocking_saga_completed | CardBlockingSaga | case-management | FinishCardBlockingSaga |  |  | saga FraudInvestigationSaga |
| card_blocking_saga_compensated | CardBlockingSaga | case-management | CompensateCardBlockingSaga |  | CASE_ACTION | audit chain |
| investigation_aborted | FraudInvestigationSaga | case-management | AbortInvestigation |  | CASE_ACTION | RM-CASE-TIMELINE; saga FraudInvestigationSaga; audit chain |
| investigation_saga_needs_attention | FraudInvestigationSaga | case-management | FlagInvestigationSagaForAttention |  |  | RM-CASE-TIMELINE |
| card_blocking_saga_needs_attention | CardBlockingSaga | case-management | FlagCardBlockingSagaForAttention |  |  | RM-CASE-TIMELINE; saga FraudInvestigationSaga |

### Notification (5)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| contact_point_resolved | Notification | notification | ResolveContactPoint |  | CARDHOLDER_DATA_ACCESS | audit chain |
| notification_sent | Notification | notification | SendNotification | fraud.notifications.status |  | PO-COMMS-HISTORY; RM-CASE-TIMELINE |
| notification_delivered | Notification | notification | RecordDeliveryReceipt | fraud.notifications.status |  | PO-COMMS-HISTORY; RM-CASE-TIMELINE |
| notification_failed | Notification | notification | RecordDeliveryFailure | fraud.notifications.status |  | PO-COMMS-HISTORY; RM-CASE-TIMELINE |
| notification_expired | Notification | notification | ExpireNotification | fraud.notifications.status |  | terminal: undelivered past its expiry |

### Customer profile (3)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| customer_profile_updated | CustomerProfile | customer-profile | UpdateCustomerProfile | fraud.profiles.updates |  | PO-GRAPH-IDENTITY; PO-FEATURE-PROFILE |
| device_registered | CustomerProfile | customer-profile | RegisterDevice |  |  | terminal: device inventory change |
| customer_profile_corrected | CustomerProfile | customer-profile | CorrectCustomerProfile |  | ADMIN_ACTION | saga CardBlockingSaga; audit chain |

### Reference data (2)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| reference_data_updated | ReferenceList | reference-data | PublishReferenceUpdate | fraud.reference.updates | CONFIGURATION_CHANGE | PO-REF-INGESTION; PO-REF-RULES; PO-REF-RISK; audit chain |
| watchlist_entry_added | ReferenceList | reference-data | AddWatchlistEntry |  |  | PO-WATCHLIST |

### Rule lifecycle (10)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| rule_drafted | Rule | rule-engine | CreateRule |  | RULE_CHANGE | audit chain |
| rule_submitted_for_review | Rule | rule-engine | SubmitRuleForReview |  | RULE_CHANGE | audit chain |
| rule_review_passed | Rule | rule-engine | ReviewRule |  | RULE_CHANGE | audit chain |
| rule_rejected | Rule | rule-engine | RejectRule |  | RULE_CHANGE | audit chain |
| rule_approved | Rule | rule-engine | ApproveRule |  | RULE_CHANGE | PO-ACTIVATE; audit chain |
| rule_activated | Rule | rule-engine | ActivateRule |  | RULE_CHANGE | audit chain |
| rule_deprecated | Rule | rule-engine | DeprecateRule |  | RULE_CHANGE | audit chain |
| rule_retired | Rule | rule-engine | RetireRule |  | RULE_CHANGE | audit chain |
| rule_rolled_back | Rule | rule-engine | RollbackRule |  | RULE_CHANGE | audit chain |
| rule_simulation_completed | Rule | rule-engine | SimulateRule |  |  | terminal: 30-day backtest report for the author |

### Model lifecycle (12)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| data_drift_detected | Model | anomaly-detection | DetectDataDrift |  |  | PO-DRIFT-RETRAIN |
| prediction_drift_detected | Model | anomaly-detection | DetectPredictionDrift |  |  | terminal: alert P3 [PDF p.15] |
| retraining_triggered | Model | anomaly-detection | TriggerRetraining |  |  | terminal: starts the offline training pipeline |
| model_registered | Model | anomaly-detection | RegisterModel |  |  | PO-VALIDATE |
| model_validated | Model | anomaly-detection | ValidateModel |  |  | PO-CHALLENGER |
| challenger_deployed | Model | anomaly-detection | DeployChallenger |  | MODEL_DEPLOYMENT | audit chain |
| model_promotion_approved | Model | anomaly-detection | ApproveModelPromotion |  | MODEL_DEPLOYMENT | PO-PROMOTE-CANARY; audit chain |
| model_promoted_to_canary | Model | anomaly-detection | PromoteModelToCanary |  | MODEL_DEPLOYMENT | PO-PROMOTE-CHAMPION; audit chain |
| model_promoted_to_champion | Model | anomaly-detection | PromoteModelToChampion |  | MODEL_DEPLOYMENT | audit chain |
| model_rolled_back | Model | anomaly-detection | RollbackModel |  | MODEL_DEPLOYMENT | audit chain |
| model_performance_computed | ModelPerformanceReport | analytics | ComputeModelPerformance |  |  | RM-MODEL-PERFORMANCE |
| challenger_evaluation_completed | ModelPerformanceReport | analytics | EvaluateChallenger |  |  | RM-MODEL-PERFORMANCE |

### Audit and compliance (17)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| audit_event_recorded | AuditChain | any service | AppendAuditEntry | fraud.audit.events |  | PO-AUDIT-APPEND |
| audit_entry_appended | AuditChain | audit-compliance | AppendAuditEntry |  |  | terminal: chain state |
| audit_gap_detected | AuditChain | audit-compliance | DetectAuditGap |  |  | PO-AUDIT-GAP |
| audit_integrity_alert_raised | AuditChain | audit-compliance | RaiseAuditIntegrityAlert |  |  | terminal: P2 alert |
| audit_chain_verified | AuditChain | audit-compliance | VerifyAuditChain |  |  | terminal: verification result for regulators |
| regulatory_report_generated | RegulatoryReport | audit-compliance | GenerateRegulatoryReport |  |  | terminal: awaits approval |
| regulatory_report_submitted | RegulatoryReport | audit-compliance | SubmitRegulatoryReport |  | ADMIN_ACTION | audit chain |
| erasure_request_received | DataSubject | audit-compliance | ReceiveErasureRequest |  |  | PO-ERASURE |
| retention_period_expired | DataSubject | audit-compliance | ExpireRetention |  |  | PO-RETENTION |
| subject_pseudonymised | DataSubject | audit-compliance | PseudonymiseSubject |  | ADMIN_ACTION | audit chain |
| audit_queried | AuditChain | audit-compliance | QueryAudit |  | CARDHOLDER_DATA_ACCESS | audit chain |
| audit_maintenance_requested | AuditMaintenance | audit-compliance | RequestAuditMaintenance |  | CONFIGURATION_CHANGE | audit chain |
| audit_maintenance_approved | AuditMaintenance | audit-compliance | ApproveAuditMaintenance |  | CONFIGURATION_CHANGE | PO-AUDIT-MAINT-EXECUTE; audit chain |
| audit_maintenance_executed | AuditMaintenance | audit-compliance | ExecuteAuditMaintenance |  | CONFIGURATION_CHANGE | audit chain |
| audit_maintenance_expired | AuditMaintenance | audit-compliance | ExpireAuditMaintenance |  | CONFIGURATION_CHANGE | audit chain |
| erasure_request_deferred | DataSubject | audit-compliance | AssessErasureRequest |  | ADMIN_ACTION | audit chain |
| erasure_request_cleared | DataSubject | audit-compliance | AssessErasureRequest |  | ADMIN_ACTION | PO-ERASURE-CLEARED; audit chain |

### API security (4)

| Event | Aggregate | Service | Command | Kafka topic | Audit type | Consumed by |
|---|---|---|---|---|---|---|
| client_authentication_failed | ApiClient | api-gateway | AuthenticateClient |  |  | terminal: security log, counted for the alerts of the area security |
| access_denied | ApiClient | api-gateway | AuthoriseRequest |  |  | terminal: security log, counted for the alerts of the area security |
| rate_limit_exceeded | ApiClient | api-gateway | LimitRate |  |  | terminal: security log, counted for the alerts of the area security |
| adaptive_rate_limit_tightened | ApiClient | api-gateway | TightenRateLimits |  | CONFIGURATION_CHANGE | audit chain |

## Commands

| Command | Aggregate or service | Trigger |
|---|---|---|
| SubmitTransaction | Transaction | actor: acquirer-client |
| EnrichTransaction | Transaction | system: transaction-ingestion |
| ReturnDecision | Transaction | system: transaction-ingestion |
| ForwardToLegacy | LegacyBridge | policy: PO-LEGACY-PARALLEL |
| CompareWithLegacyDecision | LegacyBridge | external: legacy-monolith |
| EvaluateRules | RuleEvaluation | system: risk-scoring |
| EvaluateShadowRules | RuleEvaluation | policy: PO-SHADOW |
| ScoreTransaction | ModelScoring | system: risk-scoring |
| ScoreWithChallenger | ModelScoring | system: risk-scoring |
| UpdateGraph | FraudGraph | policy: PO-GRAPH-UPDATE, PO-GRAPH-IDENTITY |
| AnalyseRelationships | FraudGraph | system: risk-scoring |
| RefreshCommunityScores | FraudGraph | scheduler: nightly |
| ApplyFraudLabel | FraudGraph | policy: PO-GRAPH-LABEL, PO-GRAPH-LABEL-CB |
| UpdateRealtimeFeatures | FeatureSet | policy: PO-FEATURES |
| RefreshProfileFeatures | FeatureSet | policy: PO-FEATURE-PROFILE |
| LoadBatchFeatures | FeatureSet | scheduler: midnight |
| ComputeScore | RiskDecision | system: transaction-ingestion |
| RaiseFraudAlert | RiskDecision | policy: PO-ALERT-RAISE |
| RequestDecisionNotice | RiskDecision | policy: PO-DECLINE-NOTICE, PO-STEPUP-FAIL-NOTICE |
| ExplainDecision | RiskDecision | actor: fraud-analyst |
| ChangeThresholdProfile | ThresholdProfile | actor: risk-director |
| RequestStepUp | StepUpChallenge | policy: PO-STEPUP |
| RecordStepUpResult | StepUpChallenge | external: mobile-app |
| ExpireStepUp | StepUpChallenge | scheduler: per challenge |
| CreateCase | FraudCase | saga: FraudInvestigationSaga |
| AssignCase | FraudCase | saga: FraudInvestigationSaga |
| StartInvestigation | FraudCase | actor: fraud-analyst |
| CheckAccountStatus | FraudCase | actor: fraud-analyst |
| CheckCaseSla | FraudCase | scheduler: every minute |
| EscalateCase | FraudCase | policy: PO-ESCALATE |
| ResolveCase | FraudCase | actor: fraud-analyst |
| ReopenCase | FraudCase | actor: fraud-analyst |
| RequestCaseNotice | FraudCase | saga: FraudInvestigationSaga, CardBlockingSaga |
| RecordCommunication | FraudCase | policy: PO-COMMS-HISTORY |
| RequestCardFreeze | CardAction | saga: FraudInvestigationSaga |
| RequestCardUnfreeze | CardAction | saga: FraudInvestigationSaga |
| RequestCardBlock | CardAction | saga: CardBlockingSaga |
| RequestCardReplacement | CardAction | saga: CardBlockingSaga |
| RecordCardActionResult | CardAction | external: issuer-card-system |
| InitiateChargeback | Chargeback | saga: FraudInvestigationSaga |
| RecordChargebackOutcome | Chargeback | external: chargeback-systems |
| StartInvestigationSaga | FraudInvestigationSaga | policy: PO-ALERT-TO-SAGA |
| FinishInvestigationSaga | FraudInvestigationSaga | system: case-management |
| CompensateInvestigationSaga | FraudInvestigationSaga | system: case-management |
| StartCardBlockingSaga | CardBlockingSaga | saga: FraudInvestigationSaga |
| FinishCardBlockingSaga | CardBlockingSaga | system: case-management |
| CompensateCardBlockingSaga | CardBlockingSaga | system: case-management |
| SendNotification | Notification | policy: PO-NOTIFY-DECISION, PO-NOTIFY-CASE |
| ResolveContactPoint | Notification | system: notification |
| RecordDeliveryReceipt | Notification | external: messaging-providers |
| RecordDeliveryFailure | Notification | external: messaging-providers; system: notification |
| ExpireNotification | Notification | scheduler: per notification |
| UpdateCustomerProfile | CustomerProfile | policy: PO-PROFILE-DECISION, PO-PROFILE-CASE |
| RegisterDevice | CustomerProfile | policy: PO-DEVICE |
| CorrectCustomerProfile | CustomerProfile | saga: CardBlockingSaga |
| PublishReferenceUpdate | ReferenceList | actor: reference-data-steward; policy: PO-WATCHLIST |
| AddWatchlistEntry | ReferenceList | external: card-network |
| RefreshReferenceCacheIngestion | transaction-ingestion | policy: PO-REF-INGESTION |
| RefreshReferenceCacheRules | rule-engine | policy: PO-REF-RULES |
| RefreshReferenceCacheRisk | risk-scoring | policy: PO-REF-RISK |
| CreateRule | Rule | actor: rule-analyst |
| SubmitRuleForReview | Rule | actor: rule-analyst |
| ReviewRule | Rule | actor: rule-manager |
| RejectRule | Rule | actor: rule-manager |
| ApproveRule | Rule | actor: risk-director |
| RecordRuleOutcome | rule-engine | policy: PO-RULE-LABELS |
| ActivateRule | Rule | policy: PO-ACTIVATE |
| DeprecateRule | Rule | actor: rule-manager |
| RetireRule | Rule | scheduler: expiry date |
| RollbackRule | Rule | actor: risk-director |
| SimulateRule | Rule | actor: rule-analyst |
| DetectDataDrift | Model | scheduler: hourly |
| DetectPredictionDrift | Model | scheduler: hourly |
| TriggerRetraining | Model | policy: PO-DRIFT-RETRAIN; scheduler: every 90 days |
| RegisterModel | Model | actor: ml-engineer |
| ValidateModel | Model | policy: PO-VALIDATE |
| DeployChallenger | Model | policy: PO-CHALLENGER |
| ApproveModelPromotion | Model | actor: risk-director |
| PromoteModelToCanary | Model | policy: PO-PROMOTE-CANARY |
| PromoteModelToChampion | Model | policy: PO-PROMOTE-CHAMPION |
| RollbackModel | Model | actor: risk-director |
| ComputeModelPerformance | ModelPerformanceReport | scheduler: daily |
| EvaluateChallenger | ModelPerformanceReport | scheduler: after 7 days |
| AppendAuditEntry | AuditChain | policy: PO-AUDIT-APPEND |
| VerifyAuditChain | AuditChain | scheduler: hourly |
| DetectAuditGap | AuditChain | system: audit-compliance |
| RaiseAuditIntegrityAlert | AuditChain | policy: PO-AUDIT-GAP |
| GenerateRegulatoryReport | RegulatoryReport | scheduler: reporting calendar |
| SubmitRegulatoryReport | RegulatoryReport | actor: compliance-auditor |
| ReceiveErasureRequest | DataSubject | actor: compliance-auditor |
| ExpireRetention | DataSubject | scheduler: daily |
| PseudonymiseSubject | DataSubject | policy: PO-RETENTION, PO-ERASURE-CLEARED |
| AuthenticateClient | ApiClient | actor: acquirer-client |
| AuthoriseRequest | ApiClient | system: api-gateway |
| LimitRate | ApiClient | system: api-gateway |
| TightenRateLimits | ApiClient | system: alert automation on fraud rate above 5% |
| CancelCase | FraudCase | saga: FraudInvestigationSaga |
| AbortInvestigation | FraudInvestigationSaga | actor: fraud-analyst |
| FlagInvestigationSagaForAttention | FraudInvestigationSaga | system: case-management |
| FlagCardBlockingSagaForAttention | CardBlockingSaga | system: case-management |
| QueryAudit | AuditChain | actor: compliance-auditor |
| RequestAuditMaintenance | AuditMaintenance | actor: platform-sre |
| ApproveAuditMaintenance | AuditMaintenance | actor: compliance-auditor |
| ExecuteAuditMaintenance | AuditMaintenance | policy: PO-AUDIT-MAINT-EXECUTE |
| ExpireAuditMaintenance | AuditMaintenance | scheduler: approval expiry |
| AssessErasureRequest | DataSubject | policy: PO-ERASURE |

## Policies (whenever event, then command)

| Policy | When | Then | Note |
|---|---|---|---|
| PO-LEGACY-PARALLEL | transaction_received | ForwardToLegacy | during migration, shadow the legacy monolith |
| PO-SHADOW | transaction_enriched | EvaluateShadowRules | rules in shadow mode |
| PO-GRAPH-UPDATE | transaction_enriched | UpdateGraph | graph is updated asynchronously, 1-5 s staleness [PDF p.12] |
| PO-GRAPH-IDENTITY | customer_profile_updated | UpdateGraph | phones, emails and home addresses link customers; a transaction does not carry them |
| PO-FEATURES | transaction_enriched | UpdateRealtimeFeatures | real-time feature tier |
| PO-ALERT-RAISE | risk_decision_made | RaiseFraudAlert | when action is manual review or decline |
| PO-DECLINE-NOTICE | risk_decision_made | RequestDecisionNotice | when action is auto-decline, alert the cardholder [PDF p.12] |
| PO-STEPUP | risk_decision_made | RequestStepUp | when action is step-up |
| PO-STEPUP-FAIL-NOTICE | step_up_failed, step_up_timed_out | RequestDecisionNotice | failed challenge ends in a decline notice |
| PO-ALERT-TO-SAGA | fraud_alert_raised | StartInvestigationSaga | alert starts the Fraud Investigation Saga |
| PO-PROFILE-DECISION | risk_decision_made | UpdateCustomerProfile | incremental profile update |
| PO-DEVICE | risk_decision_made | RegisterDevice | device seen on an approved decision joins the inventory |
| PO-PROFILE-CASE | case_resolved | UpdateCustomerProfile | fraud outcomes update the profile |
| PO-GRAPH-LABEL | case_resolved | ApplyFraudLabel | confirmed fraud marks graph nodes |
| PO-GRAPH-LABEL-CB | chargeback_outcome_received | ApplyFraudLabel | late labels from chargebacks, 30-90 days |
| PO-NOTIFY-DECISION | decision_notice_requested | SendNotification | notification conforms to the risk scoring schema [PDF p.5] |
| PO-NOTIFY-CASE | case_notice_requested | SendNotification | case and card action notices |
| PO-COMMS-HISTORY | notification_sent, notification_delivered, notification_failed | RecordCommunication | customer communication history on the case timeline [PDF p.4] |
| PO-FEATURE-PROFILE | customer_profile_updated | RefreshProfileFeatures | profile changes feed the feature store, one-way dependency |
| PO-ESCALATE | case_sla_breached | EscalateCase | manual review SLA is 4 hours [PDF p.12] |
| PO-WATCHLIST | watchlist_entry_added | PublishReferenceUpdate | a new watchlist entry becomes a reference update for all consumers |
| PO-REF-INGESTION | reference_data_updated | RefreshReferenceCacheIngestion | broadcast consumer |
| PO-REF-RULES | reference_data_updated | RefreshReferenceCacheRules | broadcast consumer |
| PO-REF-RISK | reference_data_updated | RefreshReferenceCacheRisk | broadcast consumer |
| PO-ACTIVATE | rule_approved | ActivateRule | activation at the effective date, after 7 days in shadow, as an atomic rule set swap [PDF pp.17, 32] |
| PO-RULE-LABELS | case_resolved, chargeback_outcome_received | RecordRuleOutcome | labels for backtests and shadow comparisons |
| PO-DRIFT-RETRAIN | data_drift_detected | TriggerRetraining | PSI above 0.25 [PDF p.33] |
| PO-VALIDATE | model_registered | ValidateModel | holdout validation |
| PO-CHALLENGER | model_validated | DeployChallenger | shadow for at least 7 days [PDF p.33] |
| PO-PROMOTE-CANARY | model_promotion_approved | PromoteModelToCanary | 5% canary [PDF p.33]; human approval is the governance gate |
| PO-PROMOTE-CHAMPION | model_promoted_to_canary | PromoteModelToChampion | after the canary window with no regression |
| PO-AUDIT-APPEND | audit_event_recorded | AppendAuditEntry | chain order assigned by the audit store |
| PO-AUDIT-GAP | audit_gap_detected | RaiseAuditIntegrityAlert | missing event or broken chain |
| PO-RETENTION | retention_period_expired | PseudonymiseSubject | pseudonymise after the retention period |
| PO-ERASURE | erasure_request_received | AssessErasureRequest | assess against the legal retention period; a deferred request is completed by PO-RETENTION at expiry |
| PO-ERASURE-CLEARED | erasure_request_cleared | PseudonymiseSubject | no retention duty remains, so the subject can be pseudonymised now |
| PO-AUDIT-MAINT-EXECUTE | audit_maintenance_approved | ExecuteAuditMaintenance | execution is automatic after the second approval, never a manual step |

## Aggregates

| Aggregate | Owning service | Events |
|---|---|---:|
| Transaction | transaction-ingestion | 6 |
| LegacyBridge | transaction-ingestion | 2 |
| RuleEvaluation | rule-engine | 2 |
| Rule | rule-engine | 10 |
| ModelScoring | anomaly-detection | 2 |
| Model | anomaly-detection | 10 |
| FraudGraph | graph-analysis | 4 |
| FeatureSet | feature-store | 3 |
| RiskDecision | risk-scoring | 5 |
| ThresholdProfile | risk-scoring | 1 |
| StepUpChallenge | risk-scoring | 4 |
| CustomerProfile | customer-profile | 3 |
| ReferenceList | reference-data | 2 |
| FraudCase | case-management | 11 |
| CardAction | case-management | 12 |
| Chargeback | case-management | 3 |
| FraudInvestigationSaga | case-management | 5 |
| CardBlockingSaga | case-management | 4 |
| Notification | notification | 5 |
| AuditChain | audit-compliance | 6 |
| AuditMaintenance | audit-compliance | 4 |
| RegulatoryReport | audit-compliance | 2 |
| DataSubject | audit-compliance | 5 |
| ModelPerformanceReport | analytics | 2 |
| ApiClient | api-gateway | 4 |

## Read models

| Id | Name | Owner | Refresh | Fed by |
|---|---|---|---|---|
| RM-FRAUD-STATS | Real-time fraud statistics | analytics | continuous | risk_decision_made |
| RM-GEO-HEATMAP | Geographic heat map | analytics | every minute | risk_decision_made, transaction_enriched |
| RM-RULE-EFFECTIVENESS | Rule effectiveness | analytics | continuous | rule_evaluated, fraud_alert_raised, case_resolved, chargeback_outcome_received |
| RM-MODEL-PERFORMANCE | Model performance | analytics | daily | ml_scored, challenger_scored, case_resolved, chargeback_outcome_received, model_performance_computed, challenger_evaluation_completed |
| RM-CASE-BACKLOG | Case management backlog | analytics | continuous | case_created, case_assigned, case_escalated, case_resolved, case_reopened, case_cancelled |
| RM-CASE-TIMELINE | Case investigation timeline | case-management | continuous | fraud_alert_raised, case_created, case_assigned, case_investigation_started, case_escalated, case_resolved, account_status_retrieved, card_frozen, card_unfrozen, card_blocked, notification_sent, notification_delivered, notification_failed, case_cancelled, card_freeze_failed, card_unfreeze_failed, card_block_failed, card_replacement_failed, card_replacement_issued, chargeback_initiated, chargeback_submission_failed, investigation_aborted, investigation_saga_needs_attention, card_blocking_saga_needs_attention |

## External integration points

| System | Events | Commands triggered by it |
|---|---|---|
| card-network | transaction_received, watchlist_entry_added | AddWatchlistEntry |
| core-banking | account_status_retrieved |  |
| mobile-app | step_up_requested, step_up_succeeded, step_up_failed, notification_sent | RecordStepUpResult |
| third-party-enrichment | transaction_enriched |  |
| regulatory-reporting | regulatory_report_submitted |  |
| legacy-monolith | legacy_transaction_forwarded, legacy_decision_compared | CompareWithLegacyDecision |
| chargeback-systems | chargeback_initiated, chargeback_outcome_received, chargeback_submission_failed | RecordChargebackOutcome |
| issuer-card-system | card_freeze_requested, card_frozen, card_freeze_failed, card_unfreeze_requested, card_unfrozen, card_block_requested, card_blocked, card_replacement_requested, card_replacement_issued, card_unfreeze_failed, card_block_failed, card_replacement_failed | RecordCardActionResult |
| messaging-providers | notification_sent, notification_delivered, notification_failed | RecordDeliveryReceipt, RecordDeliveryFailure |

## Kafka mapping

| Topic | Events |
|---|---|
| fraud.transactions.raw | transaction_received |
| fraud.transactions.enriched | transaction_enriched |
| fraud.decisions | risk_decision_made |
| fraud.alerts | fraud_alert_raised |
| fraud.rules.evaluations | rule_evaluated, rule_shadow_evaluated |
| fraud.ml.scores | ml_scored, challenger_scored |
| fraud.graph.signals | graph_signals_computed |
| fraud.cases.events | case_created, case_assigned, case_investigation_started, case_escalated, case_resolved, case_reopened, card_freeze_requested, card_frozen, card_unfreeze_requested, card_unfrozen, card_block_requested, card_blocked, card_replacement_requested, card_replacement_issued, chargeback_initiated, chargeback_outcome_received, case_cancelled |
| fraud.notifications | decision_notice_requested, case_notice_requested |
| fraud.notifications.status | notification_sent, notification_delivered, notification_failed, notification_expired |
| fraud.profiles.updates | customer_profile_updated |
| fraud.reference.updates | reference_data_updated |
| fraud.audit.events | audit_event_recorded |

## Audit coverage [PDF p.26]

| Audit type | Events |
|---|---|
| ADMIN_ACTION | customer_profile_corrected, regulatory_report_submitted, subject_pseudonymised, erasure_request_deferred, erasure_request_cleared |
| CARDHOLDER_DATA_ACCESS | risk_explanation_accessed, contact_point_resolved, audit_queried |
| CASE_ACTION | case_resolved, card_frozen, card_unfrozen, card_blocked, card_replacement_issued, chargeback_initiated, investigation_saga_compensated, card_blocking_saga_compensated, investigation_aborted |
| CONFIGURATION_CHANGE | reference_data_updated, adaptive_rate_limit_tightened, audit_maintenance_requested, audit_maintenance_approved, audit_maintenance_executed, audit_maintenance_expired |
| FRAUD_DECISION | risk_decision_made |
| MODEL_DEPLOYMENT | challenger_deployed, model_promotion_approved, model_promoted_to_canary, model_promoted_to_champion, model_rolled_back |
| RULE_CHANGE | rule_drafted, rule_submitted_for_review, rule_review_passed, rule_rejected, rule_approved, rule_activated, rule_deprecated, rule_retired, rule_rolled_back |
| THRESHOLD_CHANGE | threshold_profile_changed |
