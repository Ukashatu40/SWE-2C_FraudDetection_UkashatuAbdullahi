MATCH (o:ConsumerOffset {id: $id})
SET o.next = $next, o.event_time = CASE WHEN o.event_time > $event_time THEN o.event_time ELSE $event_time END
