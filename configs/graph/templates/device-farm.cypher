// GT-04 Device farm: one device starts to use many cards within a week.
MATCH (d:Device {device_fingerprint: $device})
WITH COUNT { (:Card)-[r:SHARED_DEVICE]->(d) WHERE r.first_shared_at >= $growth_since } AS cards WHERE cards >= $farm_cards
RETURN 'GT-04' AS template, cards AS size
