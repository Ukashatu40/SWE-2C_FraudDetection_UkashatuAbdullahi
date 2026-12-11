# Event Storming: Model lifecycle

Generated from configs/events/event-model.yaml. 12 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_Model["Aggregate: Model (anomaly-detection)"]
    C_DetectDataDrift["DetectDataDrift"]:::cmd
    C_DetectPredictionDrift["DetectPredictionDrift"]:::cmd
    C_TriggerRetraining["TriggerRetraining"]:::cmd
    C_RegisterModel["RegisterModel"]:::cmd
    C_ValidateModel["ValidateModel"]:::cmd
    C_DeployChallenger["DeployChallenger"]:::cmd
    C_ApproveModelPromotion["ApproveModelPromotion"]:::cmd
    C_PromoteModelToCanary["PromoteModelToCanary"]:::cmd
    C_PromoteModelToChampion["PromoteModelToChampion"]:::cmd
    C_RollbackModel["RollbackModel"]:::cmd
    E_data_drift_detected(["data_drift_detected"]):::evt
    E_prediction_drift_detected(["prediction_drift_detected"]):::evt
    E_retraining_triggered(["retraining_triggered"]):::evt
    E_model_registered(["model_registered"]):::evt
    E_model_validated(["model_validated"]):::evt
    E_challenger_deployed(["challenger_deployed"]):::evt
    E_model_promotion_approved(["model_promotion_approved"]):::evt
    E_model_promoted_to_canary(["model_promoted_to_canary"]):::evt
    E_model_promoted_to_champion(["model_promoted_to_champion"]):::evt
    E_model_rolled_back(["model_rolled_back"]):::evt
  end
  subgraph AG_ModelPerformanceReport["Aggregate: ModelPerformanceReport (analytics)"]
    C_ComputeModelPerformance["ComputeModelPerformance"]:::cmd
    C_EvaluateChallenger["EvaluateChallenger"]:::cmd
    E_model_performance_computed(["model_performance_computed"]):::evt
    E_challenger_evaluation_completed(["challenger_evaluation_completed"]):::evt
  end
  R_RM_MODEL_PERFORMANCE[("RM-MODEL-PERFORMANCE")]:::rm
  A_risk_director(["risk-director"]):::act
  T_ComputeModelPerformance["schedule: daily"]:::act
  P_PO_CHALLENGER{"PO-CHALLENGER"}:::pol
  T_DetectDataDrift["schedule: hourly"]:::act
  T_DetectPredictionDrift["schedule: hourly"]:::act
  T_EvaluateChallenger["schedule: after 7 days"]:::act
  P_PO_PROMOTE_CANARY{"PO-PROMOTE-CANARY"}:::pol
  P_PO_PROMOTE_CHAMPION{"PO-PROMOTE-CHAMPION"}:::pol
  A_ml_engineer(["ml-engineer"]):::act
  P_PO_DRIFT_RETRAIN{"PO-DRIFT-RETRAIN"}:::pol
  T_TriggerRetraining["schedule: every 90 days"]:::act
  P_PO_VALIDATE{"PO-VALIDATE"}:::pol
  C_DetectDataDrift --> E_data_drift_detected
  C_DetectPredictionDrift --> E_prediction_drift_detected
  C_TriggerRetraining --> E_retraining_triggered
  C_RegisterModel --> E_model_registered
  C_ValidateModel --> E_model_validated
  C_DeployChallenger --> E_challenger_deployed
  C_ApproveModelPromotion --> E_model_promotion_approved
  C_PromoteModelToCanary --> E_model_promoted_to_canary
  C_PromoteModelToChampion --> E_model_promoted_to_champion
  C_RollbackModel --> E_model_rolled_back
  C_ComputeModelPerformance --> E_model_performance_computed
  E_model_performance_computed --> R_RM_MODEL_PERFORMANCE
  C_EvaluateChallenger --> E_challenger_evaluation_completed
  E_challenger_evaluation_completed --> R_RM_MODEL_PERFORMANCE
  A_risk_director --> C_ApproveModelPromotion
  T_ComputeModelPerformance --> C_ComputeModelPerformance
  P_PO_CHALLENGER --> C_DeployChallenger
  E_model_validated --> P_PO_CHALLENGER
  T_DetectDataDrift --> C_DetectDataDrift
  T_DetectPredictionDrift --> C_DetectPredictionDrift
  T_EvaluateChallenger --> C_EvaluateChallenger
  P_PO_PROMOTE_CANARY --> C_PromoteModelToCanary
  E_model_promotion_approved --> P_PO_PROMOTE_CANARY
  P_PO_PROMOTE_CHAMPION --> C_PromoteModelToChampion
  E_model_promoted_to_canary --> P_PO_PROMOTE_CHAMPION
  A_ml_engineer --> C_RegisterModel
  A_risk_director --> C_RollbackModel
  P_PO_DRIFT_RETRAIN --> C_TriggerRetraining
  E_data_drift_detected --> P_PO_DRIFT_RETRAIN
  T_TriggerRetraining --> C_TriggerRetraining
  P_PO_VALIDATE --> C_ValidateModel
  E_model_registered --> P_PO_VALIDATE
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
