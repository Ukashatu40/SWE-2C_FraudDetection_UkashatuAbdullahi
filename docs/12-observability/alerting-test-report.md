# Alerting test

Written by [alerting_test.py](../../samples/monitoring/alerting_test.py). Do not edit.

Real prom/prometheus:v3.13.7 and prom/alertmanager:v0.35.1 with the generated rules, routes, groups and inhibition. PagerDuty, Slack, mail and the gateway are stand-ins that write down what arrives. Waiting times are about 30 times shorter, so the test shows who is told what, and not how fast. The escalation after 5 and 30 minutes happens at PagerDuty and cannot be tested here.

20 of 20 checks passed.

| Check | Result |
|---|---|
| the heartbeat arrives | passed |
| Prometheus reads every source | passed |
| a healthy platform pages nobody | passed |
| P1 goes to PagerDuty with high urgency | passed |
| the page has a link to its runbook | passed |
| its consequence IngestionUnavailable fires as well | passed |
| and is hidden behind the cause | passed |
| a P1 is not repeated in Slack | passed |
| PagerDuty hears when it is over | passed |
| the gateway is told which client is attacked | passed |
| people are told too: Slack, and PagerDuty with low urgency | passed |
| the gateway hears it again and again, because it forgets after 10 minutes | passed |
| the other client is left alone | passed |
| two or more terminals in one store page the security team | passed |
| the fourth store pages again, as a campaign | passed |
| the operations team is not woken up for it | passed |
| P3 alerts arrive together in one mail | passed |
| the weekly P4 alert reaches Alertmanager | passed |
| but its mail waits for Monday | passed |
| without Prometheus the heartbeat stops, which is the alarm of the outside service | passed |
