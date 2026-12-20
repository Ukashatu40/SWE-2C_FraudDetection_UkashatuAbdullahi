# Rule catalogue (generated)

Generated from configs/rules/catalogue/ by samples/rules/generate_rule_docs.py. Do not edit by hand. The design is in [rule-engine-design.md](rule-engine-design.md).

20 rules, rule set 2026-12-28.1. Rules run in priority order, lowest number first. Thresholds are starting values (ASSUMED unless they come from the brief) and are tuned by simulation.

| Order | Rule | Name | Severity | Triggers when | Actions | Mode |
|---:|---|---|---|---|---|---|
| 10 | WL-001 | Card confirmed as compromised | critical | reference.card_status = CONFIRMED | **block**, notify PUSH | active, short-circuit |
| 20 | GEO-002 | ATM withdrawals in more than 2 countries within 60 minutes | critical | atm_distinct_countries_60m > 2 | **block**, notify PAGERDUTY | active, short-circuit |
| 30 | WL-002 | Exposed card, listed merchant or listed IP address | high | reference.card_status = EXPOSED OR reference.merchant_listed = true OR reference.ip_listed = true | score +300, step-up OTP | active |
| 100 | VEL-001 | More than 5 transactions in 10 minutes | high | txn_count_10m > 5 | score +250, flag | active |
| 110 | VEL-002 | More than 4 merchants in 30 minutes | medium | distinct_merchants_30m > 4 | score +180 | active |
| 120 | VEL-003 | More than 1,000,000 INR in 24 hours | high | amount_sum_24h > 1,000,000 AND card.product_type not in CORPORATE, BUSINESS | score +220, step-up OTP | active |
| 130 | VEL-004 | More than 3 cards on one device in an hour | high | device_distinct_cards_60m > 3 | score +300, flag | active |
| 140 | VEL-005 | Card enumeration at a merchant | critical | transaction.amount_inr ≤ 100 AND merchant_low_value_cards_10m > 30 | score +600, step-up OTP, notify SLACK | active |
| 200 | AMT-001 | Domestic transaction above 500,000 INR | medium | card.is_international = false AND transaction.amount_inr > 500,000 | score +200, step-up OTP | active |
| 210 | AMT-002 | International transaction above 100,000 INR | high | card.is_international = true AND transaction.amount_inr > 100,000 | score +250, step-up OTP | active |
| 220 | AMT-003 | Amount far above the cardholder's average | high | derived.amount_zscore_90d > 5 AND transaction.amount_inr ≥ 5,000 | score +250 | active |
| 300 | GEO-001 | Impossible travel between card-present transactions | high | derived.implied_speed_kmh > 1,000 | score +500, flag | active |
| 310 | GEO-003 | First transaction in a high-risk country | high | feature.is_new_country = true AND transaction.merchant_country ≠ profile.home_country AND reference.merchant_country_risk ≥ 80 | score +300, step-up OTP | active |
| 400 | MCC-001 | First use of a high-risk merchant category | medium | transaction.mcc in 7995, 4829, 6051, 6050 AND feature.is_new_mcc = true | score +200, step-up OTP | active |
| 410 | MCC-002 | Young card moving money to cash-like merchants | high | profile.card_age_days < 120 AND cash_like_sum_24h > 200,000 | score +450, flag | active |
| 420 | MCC-003 | Electronics purchase after a card test | high | transaction.mcc in 5732, 5045, 5722 AND transaction.amount_inr ≥ 25,000 AND amount_min_24h ≤ 100 | score +400, step-up BIOMETRIC | active |
| 500 | BEH-001 | Large night-time transaction at an unusual hour | medium | derived.local_hour between 0, 5 AND derived.is_unusual_hour = true AND derived.amount_ratio_90d > 3 | score +180 | active |
| 510 | BEH-002 | Sudden online spending on a card used in shops | medium | feature.ecom_share_90d < 0.1 AND ecom_count_24h > 3 | score +200 | shadow |
| 600 | DEV-001 | New device with an unusual amount | high | device.is_new = true AND derived.amount_zscore_90d > 3 | score +270, step-up BIOMETRIC | active |
| 610 | DEV-002 | Suspicious new device hiding its identity | high | rules.DEV-001.triggered = true AND (derived.is_anonymous_ip = true OR device.is_rooted = true OR device.browser matches (?i)headless\|phantomjs\|selenium) | score +250, flag | active |

## Why each rule exists

### Velocity

- **VEL-001** (per cardholder): Rapid spending on one card, typical after theft or a successful card test. The threshold is the brief's own example.
- **VEL-002** (per cardholder): One card used at many different merchants in a short time, which few genuine shoppers do outside a mall or a fair.
- **VEL-003** (per cardholder): Total spending on one card within a day above the limit. Corporate and business cards are excluded because such totals are normal for them.
- **VEL-004** (per device; channels: ECOMMERCE, MOBILE_WALLET, UPI): Several cards used from the same device, a sign of a stolen card list or of synthetic identities run by one person. A family shares a device, but rarely more than three cards within an hour.
- **VEL-005** (per merchant; channels: ECOMMERCE): More than 30 different cards make payments of up to 100 INR at one online merchant within 10 minutes. This is how leaked card numbers are tested (p.18). It watches the merchant because attackers spread the test over many IP addresses.

### Amount

- **AMT-001** (per cardholder): Single large domestic transaction. The threshold is the brief's own example. Large does not mean fraudulent, so the cardholder is asked to confirm.
- **AMT-002** (per cardholder): Single large transaction at a merchant outside the issuing country. The threshold is the brief's own example, applied to the amount converted to INR.
- **AMT-003** (per cardholder): More than 5 standard deviations above the 90 day mean (p.9). The 5,000 INR floor stops the rule from firing on small amounts for people whose spending hardly varies.

### Geographic

- **GEO-002** (per cardholder; channels: ATM): Cloned cards used at the same time in several countries, the Cosmos Bank pattern (p.24). Nobody can do this with one card, so the transaction is blocked and the on-call team is paged.
- **GEO-001** (per cardholder; channels: POS, ATM): The card was physically present in two countries with too little time to travel between them. Only card-present transactions count, because an online purchase says nothing about where the cardholder is. Not a block, since terminals that work offline report late.
- **GEO-003** (per cardholder): The card is used in a country it has not been used in for a year, outside the home country, and the country has a risk score of 80 or more.

### Merchant category

- **MCC-001** (per cardholder): First transaction in a year at a gambling, wire transfer, cryptocurrency or quasi-cash merchant. These categories turn a stolen card into money that cannot be recovered.
- **MCC-002** (per cardholder): More than 200,000 INR in 24 hours to cash-like merchants on a card issued less than 120 days ago. Synthetic identities build 90 days of history and then cash out (p.18), so the age limit is set above that.
- **MCC-003** (per cardholder; channels: ECOMMERCE, MOBILE_WALLET): A purchase of 25,000 INR or more at an electronics merchant on a card that also had a payment of at most 100 INR in the last 24 hours. This is the second half of the attack on leaked cards (p.18).

### Watchlist

- **WL-001** (per cardholder): The card is on the list of confirmed compromised cards. Runs first and stops evaluation, because nothing a later rule finds could change the outcome.
- **WL-002** (per network; channels: ECOMMERCE, MOBILE_WALLET, UPI): The card was part of a breach but has no confirmed misuse, or the merchant or IP address is on a watchlist. Blocking would lock out up to 12 million cardholders after a breach like the one on p.18, so the cardholder is asked to authenticate.

### Behavioural

- **BEH-001** (per cardholder): Between midnight and 05:59 local time, at an hour this cardholder does not normally use the card, for more than 3 times their average amount. All three are needed, since each alone is common.
- **BEH-002** (per cardholder; channels: ECOMMERCE): Less than 10% of the card's transactions in 90 days were online, and now there are more than 3 online transactions within 24 hours. Matches stolen card details or a taken-over account.

### Device network

- **DEV-001** (per device; channels: ECOMMERCE, MOBILE_WALLET, UPI): First use of a device together with an amount more than 3 standard deviations above the cardholder's mean. A new device alone is normal, so it is not enough.
- **DEV-002** (per network; channels: ECOMMERCE, MOBILE_WALLET, UPI): Builds on DEV-001 (rule chaining). The new device also hides behind a VPN, proxy or Tor, is rooted, or runs an automated browser.

## Windows the rules can use

From configs/features/windows.yaml. A rule with any other window is rejected when it is created.

| Feature | Stream | Aggregate | Of | Window |
|---|---|---|---|---|
| txn_count_1m | card_all | count | transaction.id | 1m |
| txn_count_5m | card_all | count | transaction.id | 5m |
| txn_count_10m | card_all | count | transaction.id | 10m |
| txn_count_30m | card_all | count | transaction.id | 30m |
| txn_count_60m | card_all | count | transaction.id | 60m |
| distinct_merchants_30m | card_all | count_distinct | transaction.merchant_id | 30m |
| distinct_merchants_60m | card_all | count_distinct | transaction.merchant_id | 60m |
| distinct_countries_24h | card_all | count_distinct | transaction.merchant_country | 24h |
| seconds_since_previous | card_all | previous_age_s | transaction.id | 24h |
| amount_sum_1h | card_all | sum | transaction.amount_inr | 1h |
| amount_sum_6h | card_all | sum | transaction.amount_inr | 6h |
| amount_sum_12h | card_all | sum | transaction.amount_inr | 12h |
| amount_sum_24h | card_all | sum | transaction.amount_inr | 24h |
| amount_min_24h | card_all | min | transaction.amount_inr | 24h |
| amount_max_24h | card_all | max | transaction.amount_inr | 24h |
| amount_avg_24h | card_all | avg | transaction.amount_inr | 24h |
| atm_distinct_countries_60m | card_atm | count_distinct | transaction.merchant_country | 60m |
| ecom_count_24h | card_ecommerce | count | transaction.id | 24h |
| cash_like_sum_24h | card_cash_like | sum | transaction.amount_inr | 24h |
| prev_present_country | card_present | previous | transaction.merchant_country | 24h |
| prev_present_age_s | card_present | previous_age_s | transaction.id | 24h |
| device_distinct_cards_60m | device_all | count_distinct | transaction.card | 60m |
| ip_distinct_cards_10m | network_all | count_distinct | transaction.card | 10m |
| terminal_distinct_cards_60m | terminal_all | count_distinct | transaction.card | 60m |
| merchant_low_value_cards_10m | merchant_low_value | count_distinct | transaction.card | 10m |
