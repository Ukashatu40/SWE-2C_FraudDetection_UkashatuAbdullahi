# Model features (generated)

Generated from configs/ml/features.yaml by samples/ml/generate_ml_docs.py. Do not edit by hand. The design is in [feature-store.md](feature-store.md).

40 features in the six categories of p.10. The time to live is the one of the Redis key.

## Transaction

| Feature | Tier | Source | Time to live |
|---|---|---|---|
| amount_inr | request | the transaction | - |
| is_ecommerce | request | the transaction | - |
| is_atm | request | the transaction | - |
| is_cash_like_mcc | request | the transaction | - |
| is_electronics_mcc | request | the transaction | - |
| local_hour | request | the transaction | - |
| is_weekend | request | the transaction | - |
| is_international | request | the transaction | - |

## Cardholder

| Feature | Tier | Source | Time to live |
|---|---|---|---|
| avg_amount_90d | profile | customer-profile, sent with the transaction | - |
| stddev_amount_90d | profile | customer-profile, sent with the transaction | - |
| card_age_days | profile | customer-profile, sent with the transaction | - |
| is_unusual_hour | profile | customer-profile, sent with the transaction | - |
| ecom_share_90d | batch | daily job, Redis | 25 h |
| is_new_country | batch | daily job, Redis | 25 h |
| is_new_mcc | batch | daily job, Redis | 25 h |

## Velocity

| Feature | Tier | Source | Time to live |
|---|---|---|---|
| txn_count_1m | realtime | card_all: count of id, 1m | 24h |
| txn_count_5m | realtime | card_all: count of id, 5m | 24h |
| txn_count_10m | realtime | card_all: count of id, 10m | 24h |
| txn_count_30m | realtime | card_all: count of id, 30m | 24h |
| txn_count_60m | realtime | card_all: count of id, 60m | 24h |
| amount_sum_1h | realtime | card_all: sum of amount inr, 1h | 24h |
| amount_sum_6h | realtime | card_all: sum of amount inr, 6h | 24h |
| amount_sum_12h | realtime | card_all: sum of amount inr, 12h | 24h |
| amount_sum_24h | realtime | card_all: sum of amount inr, 24h | 24h |
| amount_min_24h | realtime | card_all: min of amount inr, 24h | 24h |
| distinct_merchants_60m | realtime | card_all: count distinct of merchant id, 60m | 24h |
| distinct_countries_24h | realtime | card_all: count distinct of merchant country, 24h | 24h |
| device_distinct_cards_60m | realtime | device_all: count distinct of card, 60m | 60m |
| ip_distinct_cards_10m | realtime | network_all: count distinct of card, 10m | 10m |
| merchant_low_value_cards_10m | realtime | merchant_low_value: count distinct of card, 10m | 10m |

## Distance

| Feature | Tier | Source | Time to live |
|---|---|---|---|
| km_from_previous | realtime | card_present: previous of merchant country, 24h | 24h |
| km_from_home | profile | customer-profile, sent with the transaction | - |
| implied_speed_kmh | realtime | card_present: previous of merchant country, 24h | 24h |

## Device and network

| Feature | Tier | Source | Time to live |
|---|---|---|---|
| device_match_score | request | the transaction | - |
| is_new_device | request | the transaction | - |
| is_rooted | request | the transaction | - |
| is_anonymous_ip | request | the transaction | - |

## Derived

| Feature | Tier | Source | Time to live |
|---|---|---|---|
| amount_zscore_90d | profile | customer-profile, sent with the transaction | - |
| amount_ratio_90d | profile | customer-profile, sent with the transaction | - |
| seconds_since_previous | realtime | card_all: previous age s of id, 24h | 24h |

## Named by the brief, not used yet

| Feature | Reason |
|---|---|
| is_holiday | needs a holiday calendar per market in reference-data |
| preferred_merchants | top 10 merchants per card; the synthetic data has no merchant loyalty |
| distance_to_nearest_visited_merchant | needs merchant coordinates; the contract carries the country only |
| imei | collected by the device SDK, which is not specified yet |
| recency_of_first_transaction_with_merchant | 365 days of merchant history per card; batch tier |
