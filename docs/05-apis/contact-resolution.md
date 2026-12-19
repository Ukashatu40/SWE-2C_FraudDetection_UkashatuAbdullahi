# Contact resolution (internal)

RPC: fraud.services.v1.ContactResolutionService/ResolveContactPoints. Contract: api-specs/protobuf/fraud/services/v1/contact_api.proto. Policy: configs/grpc/service-policies.yaml.

## Why it exists

Notification requests on Kafka carry no contact details on purpose (event model: contact_point_resolved is never published). The notification service therefore asks customer-profile for the contact points at send time, using the HMAC card hash that the request already carries.

## Decisions

- **Separate service, not a new GetProfile field.** Only the notification identity may call it, so the mesh policy can deny everyone else, and it can be switched off on its own.
- **Purpose limits the answer.** Step-up: push and SMS only, because the challenge is time-critical. Decline alert: any verified channel. Case update and correction: SMS or email. The channel lists are ASSUMED and are configuration of customer-profile.
- **Nothing is kept.** Notification uses the values for the send and drops them. Logs show the channel and a masked value only.
- **Every call is audited.** Each call produces contact_point_resolved, audit type CARDHOLDER_DATA_ACCESS, with notification_id and customer_ref (a token) and never the value.
- **No contact is a recorded failure.** NOT_FOUND or FAILED_PRECONDITION makes notification record notification_failed through RecordDeliveryFailure (trigger system: notification), so the case timeline shows it. It is not retried.
- **Timing.** Deadline 100 ms, retried only on UNAVAILABLE with the read backoff. A step-up notice must start well inside the step-up expiry.

## Open

- NotificationStatus must carry a failure reason such as NO_CONTACT_POINT; to confirm against notification_events.proto.
- Whether fraud alerts need any consent or quiet-hours handling in a market is a legal question; they are treated as service messages here.
