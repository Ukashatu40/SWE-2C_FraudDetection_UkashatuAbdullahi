# Audit service: dual authorisation of maintenance

Generated from configs/audit/audit-design.yaml.

```mermaid
sequenceDiagram
  participant SRE as platform-sre
  participant AUD as Audit service
  participant CA as compliance-auditor
  participant CH as Audit chain
  SRE->>AUD: RequestAuditMaintenance (operation and parameters)
  AUD->>CH: audit entry, request recorded
  AUD-->>CA: approval needed, expires after 4 hours
  alt a different person approves in time
    CA->>AUD: ApproveAuditMaintenance
    AUD->>CH: audit entry, approval recorded
    Note over AUD: policy PO-AUDIT-MAINT-EXECUTE starts execution, no person does
    AUD->>AUD: ExecuteAuditMaintenance (only the approved operation)
    AUD->>CH: audit entry, execution recorded
  else nobody approves in time
    AUD->>AUD: ExpireAuditMaintenance
    AUD->>CH: audit entry, expiry recorded
  end
```
