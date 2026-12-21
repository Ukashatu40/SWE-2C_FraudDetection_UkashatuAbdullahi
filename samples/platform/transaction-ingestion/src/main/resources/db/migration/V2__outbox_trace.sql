-- The trace of the payment, so that the event sent later by the relay joins it (configs/observability/tracing.yaml propagation).
-- W3C traceparent, 55 characters; empty outside a trace.
ALTER TABLE outbox ADD COLUMN traceparent text;
