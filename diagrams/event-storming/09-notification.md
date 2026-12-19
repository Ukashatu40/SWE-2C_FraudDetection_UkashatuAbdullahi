# Event Storming: Notification

Generated from configs/events/event-model.yaml. 5 events. Colours: blue command, orange event, purple policy, green read model, pink external system, light blue role or trigger.

```mermaid
flowchart TB
  subgraph AG_Notification["Aggregate: Notification (notification)"]
    C_ResolveContactPoint["ResolveContactPoint"]:::cmd
    C_SendNotification["SendNotification"]:::cmd
    C_RecordDeliveryReceipt["RecordDeliveryReceipt"]:::cmd
    C_RecordDeliveryFailure["RecordDeliveryFailure"]:::cmd
    C_ExpireNotification["ExpireNotification"]:::cmd
    E_contact_point_resolved(["contact_point_resolved"]):::evt
    E_notification_sent(["notification_sent<br/>fraud.notifications.status"]):::evt
    E_notification_delivered(["notification_delivered<br/>fraud.notifications.status"]):::evt
    E_notification_failed(["notification_failed<br/>fraud.notifications.status"]):::evt
    E_notification_expired(["notification_expired<br/>fraud.notifications.status"]):::evt
  end
  X_messaging_providers{{"messaging-providers"}}:::ext
  X_mobile_app{{"mobile-app"}}:::ext
  R_RM_CASE_TIMELINE[("RM-CASE-TIMELINE")]:::rm
  T_ExpireNotification["schedule: per notification"]:::act
  T_RecordDeliveryFailure["system: notification"]:::act
  T_ResolveContactPoint["system: notification"]:::act
  P_PO_NOTIFY_DECISION{"PO-NOTIFY-DECISION"}:::pol
  G_decision_notice_requested(["decision_notice_requested<br/>stage: decision"]):::ghost
  P_PO_NOTIFY_CASE{"PO-NOTIFY-CASE"}:::pol
  G_case_notice_requested(["case_notice_requested<br/>stage: case"]):::ghost
  P_PO_COMMS_HISTORY{"PO-COMMS-HISTORY"}:::pol
  GC_RecordCommunication["RecordCommunication<br/>stage: case"]:::ghost
  C_ResolveContactPoint --> E_contact_point_resolved
  C_SendNotification --> E_notification_sent
  E_notification_sent -.-> X_messaging_providers
  E_notification_sent -.-> X_mobile_app
  E_notification_sent --> R_RM_CASE_TIMELINE
  C_RecordDeliveryReceipt --> E_notification_delivered
  E_notification_delivered -.-> X_messaging_providers
  E_notification_delivered --> R_RM_CASE_TIMELINE
  C_RecordDeliveryFailure --> E_notification_failed
  E_notification_failed -.-> X_messaging_providers
  E_notification_failed --> R_RM_CASE_TIMELINE
  C_ExpireNotification --> E_notification_expired
  T_ExpireNotification --> C_ExpireNotification
  X_messaging_providers --> C_RecordDeliveryFailure
  T_RecordDeliveryFailure --> C_RecordDeliveryFailure
  X_messaging_providers --> C_RecordDeliveryReceipt
  T_ResolveContactPoint --> C_ResolveContactPoint
  P_PO_NOTIFY_DECISION --> C_SendNotification
  G_decision_notice_requested --> P_PO_NOTIFY_DECISION
  P_PO_NOTIFY_CASE --> C_SendNotification
  G_case_notice_requested --> P_PO_NOTIFY_CASE
  E_notification_delivered --> P_PO_COMMS_HISTORY
  P_PO_COMMS_HISTORY --> GC_RecordCommunication
  E_notification_failed --> P_PO_COMMS_HISTORY
  E_notification_sent --> P_PO_COMMS_HISTORY
  classDef cmd fill:#bcd7ff,stroke:#2b5fa8,color:#000
  classDef evt fill:#ffc58a,stroke:#b35c00,color:#000
  classDef pol fill:#d9c2f0,stroke:#6b3fa0,color:#000
  classDef rm fill:#bfe3bf,stroke:#2e7d32,color:#000
  classDef ext fill:#f6b6d0,stroke:#a8326a,color:#000
  classDef act fill:#dbe9f6,stroke:#4a6f94,color:#000
  classDef ghost fill:#eeeeee,stroke:#888888,stroke-dasharray:4 3,color:#333
```
