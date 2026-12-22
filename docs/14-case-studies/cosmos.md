# Case study C2: Cosmos Bank, 2018 [PDF p.24]

The figures of p.24 were checked against contemporary reports on 2026-12-22 ([finding 8 of ERROR_DETECTION.md](../ERROR_DETECTION.md)). The total (94.42 crore INR) and the three SWIFT transfers to Hong Kong (13.92 crore INR) agree. The 14,849 withdrawals do not all belong to "28 countries": about 12,000 were Visa withdrawals abroad (about 78 crore INR) and 2,849 were RuPay withdrawals in India (about 2.5 crore INR), and the cash-out took about two hours on 11 August, not 36 hours ([KrebsOnSecurity](https://krebsonsecurity.com/2018/08/indian-bank-hit-in-13-5m-cyberheist-after-fbi-atm-cashout-warning/), [Security Affairs](https://securityaffairs.com/75406/cyber-crime/cosmos-bank-cyberheist.html)). Reports differ on the number of countries (21 or 28).

## What failed

The attackers put a proxy switch between the cash machines and the core banking system (CBS). It approved withdrawals without asking the CBS. Every control that sat behind the switch saw nothing.

This is the main lesson for our design: **a fraud engine that is called by the switch can be bypassed together with the switch.** Better rules would not have helped. So the three detectors below read from different places, and one of them compares the switch with the CBS.

| Detector | Reads | Works when the switch is compromised |
|---|---|---|
| GEO-002 in the rule engine, blocks the payment | the decision path | No |
| (a) Geographic velocity service | messages of the ATM network, next to the switch | Yes, if the feed comes from the network and not from the switch |
| (b) SWIFT monitor | copy of outgoing SWIFT messages at the gateway | Yes |
| (c) Integrity check | switch log and CBS log, shipped separately | Yes, this is its purpose |

ShieldPay is a payment processor without SWIFT or a CBS of its own. (b) and (c) are therefore specified for a bank like Cosmos and are not part of the ShieldPay topic list.

## (a) Geographic velocity service

| Property | Value |
|---|---|
| Input | ATM withdrawals, key card_number_hash |
| Consumer group | geo-velocity, one instance per partition at most |
| State | per card: country -> time of the latest withdrawal, in RocksDB with a changelog topic |
| Window | 60 minutes sliding, event time, late events accepted for 10 minutes |
| Alert | P1 when more than 2 countries are in the window; one alert per card and window |
| Output | alert to the on-call team and a request to block the card |

**Partitioning.** The brief asks for a count per card, "partitioned by country". Taken literally as a Kafka key, this would break the detector: the withdrawals of one card in three countries would go to three partitions, and no consumer would see more than one country. The topic is therefore partitioned by card, as everywhere else in this design, and the state inside a card is grouped by country.

The rule engine has the same check inline as GEO-002. The duplicate is intended: the rule blocks, and the service still sees the withdrawals that never reach the rule engine.

## (b) SWIFT monitor

Profile of the last 12 months, refreshed daily and excluding transfers under investigation:

| Feature | Test |
|---|---|
| Amount | logarithm of the amount more than 3 standard deviations above the mean. Raw amounts are skewed, which would inflate the standard deviation and hide large transfers |
| Frequency | transfers so far today more than 3 standard deviations above the daily mean, days without transfers included |
| Destination | a country without any transfer in 12 months. There is no meaningful standard deviation for a category, so a new value counts as a deviation |

One deviation holds the transfer for a second approval. A SWIFT transfer can wait some minutes, a card payment cannot, so holding is acceptable here. With few transfers a year the profile is weak, so a fixed amount limit applies as well.

## (c) Integrity check

A stream join of both logs on the authorisation id, with a limit of 30 seconds:

| Finding | Meaning |
|---|---|
| Approval in the switch log, nothing in the CBS log | the Cosmos pattern: a proxy approves on its own |
| Entry in the CBS log, nothing in the switch log | lost log, or a direct posting |
| Both present, different amounts | changed on the way |

- The 30 seconds run on the clock and not on the next log entry. Otherwise a CBS log that falls silent would raise no alert.
- The log agents run outside the administration of the switch and sign their entries. An attacker who controls the switch must not be able to write both logs.
- Missing heartbeats from a log agent raise the same alert as a mismatch.
- More than 3 findings in a minute (ASSUMED) put ATM approvals into a restricted mode: low limits, domestic only. A person lifts it.

## What it would have changed

ESTIMATE, assuming an even spread. With the figures of p.24 (80.50 crore INR in 14,849 withdrawals over 36 hours, about 7 a minute), 3 to 4 withdrawals or about 0.19 million INR pass within the 30 seconds of check (c), against 805 million INR over the whole attack. With the reported figures (about 12,000 withdrawals abroad worth about 78 crore INR in about two hours, about 90 a minute at 65,000 INR each), about 45 withdrawals or 2.9 million INR pass in those 30 seconds, against about 780 million INR. The faster attack makes the velocity rule fire sooner, so the share lost before the alert stays below 0.4% in both cases. The real figure depends on how fast the restricted mode is applied.

## Demonstration

`python samples/cases/cosmos_demo.py` runs the three detectors on an invented timeline and checks the limits: two countries are allowed, 29 seconds are in time. It is part of the check runner.
