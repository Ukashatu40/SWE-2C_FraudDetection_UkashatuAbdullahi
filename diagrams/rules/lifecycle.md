# Rule lifecycle

Generated from configs/rules/lifecycle.yaml.

```mermaid
stateDiagram-v2
  [*] --> draft: CreateRule (rule-analyst)
  draft --> review: SubmitRuleForReview (rule-analyst)
  review --> draft: RejectRule (rule-manager)
  review --> review: ReviewRule (rule-manager)
  review --> approved: ApproveRule (risk-director)
  approved --> active: ActivateRule (system)
  active --> deprecated: DeprecateRule (rule-manager)
  deprecated --> retired: RetireRule (system)
  retired --> [*]
```

| From | To | Command | Who | Condition |
|---|---|---|---|---|
| draft | review | SubmitRuleForReview | rule-analyst | valid against the schema; simulation report attached |
| review | draft | RejectRule | rule-manager | reason given |
| review | review | ReviewRule | rule-manager | reviewer is not the author |
| review | approved | ApproveRule | risk-director | review passed; approver is neither the author nor the reviewer |
| approved | active | ActivateRule | system | 7 days in shadow; shadow criteria met; effective date reached |
| active | deprecated | DeprecateRule | rule-manager | reason given |
| deprecated | retired | RetireRule | system | expiry date reached |

| State | Meaning |
|---|---|
| draft | Being written. Editable by its author. |
| review | Content is frozen. The manager checks logic, simulation and wording. |
| approved | Signed off by the director. Runs in shadow mode: evaluated on live traffic without influence. |
| active | Part of the active rule set and counts in decisions. |
| deprecated | Marked for removal, with a reason. Still counts in decisions until retired. |
| retired | No longer evaluated. Kept for ever, with its history. |
