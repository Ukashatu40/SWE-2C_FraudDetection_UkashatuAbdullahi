# Runbook template

A runbook is written for a person who is woken up at night and did not build the service. Write it in [runbooks.yaml](../../../configs/monitoring/runbooks.yaml), next to its alert in [alerts.yaml](../../../configs/monitoring/alerts.yaml). The generator writes the page, and the checker refuses a P1 or P2 alert without one.

```yaml
NameOfTheAlert:
  symptoms: []      # what people and dashboards see, and what it means for customers
  first: ""         # optional: do this before you look for the cause, for example roll back
  diagnosis: []     # questions in the order of their probability; a step can be {do: "...", run: "command or query"}
  remediation: []   # the fastest safe step first; say what must NOT be done
  escalation: []    # whom to tell besides the person on duty, and after which time or value
  over: ""          # a number that shows that it is over
```

## Before it is used

- [ ] Another person has followed it on a test system without asking.
- [ ] Every command runs with the role *operator*.
- [ ] No step needs a card number, a key or a password in clear text.
- [ ] Rolling back is named before repairing.
- [ ] The value under "over" is on a dashboard.

## After every use

Change what was wrong or missing on the same day. Write down the time from the alert to the first useful step.
