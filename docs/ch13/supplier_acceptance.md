# Team 10 supplier acceptance

**Decision status on 6 December 2026:** Yuting Zhang confirmed the listed active components, applicable terms review, absence of hosted inference charges and local processing for local classroom testing. This decision applies to bus.jpg solely for local course testing. See [the per-item acceptance ledger](supplier_acceptance_by_item.csv).

| Item for the owner | Evidence available for the decision |
| --- | --- |
| Technical configuration | Application d1da058 passed the local browser workflow using the YOLO checkpoint and Gemma model identified in the run record. |
| Costs and data | The observed workflow used local YOLO and Ollama inference. The recorded calls used no paid hosted inference API. Hardware, electricity, connectivity and team labor were not costed. |
| Software and weights | The supply register lists component versions and applicable notices separately from YOLO and Gemma model terms. No enterprise entitlement or independent acquisition receipt for the YOLO weights is recorded. |
| Input and deliverables | The test used bus.jpg from the installed Ultralytics package. Separate photo permission and attribution remain unverified, including for screenshots that reproduce it. |
| Reproduction scope | Same-host isolated application replay is evidenced. A fresh operating-system run is a separate verification item. |

[Component and terms register](supply_register.csv) · [Observed run, model identities and elapsed time](../../evidence/ch13/2026-12-06/final/live/run.json)
