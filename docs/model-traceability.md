# Team 10 Model Traceability

This earlier crosswalk describes the November 2 export. Chapter 13 uses the later November 22 snapshot and records its limits in [the model reconciliation](ch13/divergence_records.md).

Baseline: [Business and Mission Analysis — Team 10](team10-business-mission-analysis.pdf) and [Innoslate project 814](https://cloud.innoslate.com/cornell/p/814/dashboard). The native 2026-11-02 XML baseline and diagram exports are versioned in `docs/innoslate-exports/`. See [implementation traceability](implementation-traceability.md).

## Report and repository mapping

| Report section / pages | Supplied content | Repository use |
| --- | --- | --- |
| 1.1, pp. 3–6 | Problem, SWOT, successful mission episode | README mission and SPEC N01 |
| 1.2, pp. 7–8 | Four solution classes and conditional preference | Integrated evidence workflow; toolchain ADR context |
| 1.3, pp. 9–11 | Acquisition, deployment, operation, support and retirement | Life-cycle responsibilities below |
| 1.4, pp. 12–14 | Assumptions A1–A13 and prototype constraints | Validation obligations below and SPEC exceptions |
| 1.5, pp. 15–19; Figure 1, Table 4 | A.0–A.8 system context; I1–I8 exchanges | context.md and eight boundary directories |
| 1.6, pp. 20–24; Tables 5–6 | Stakeholders and N01–N21 MOEs | SPEC needs and proposed acceptance criteria |
| 1.7, pp. 25–31; Figures 2–3 | Cross-role OpsCon and primary episode sequence | README OpsCon and exception behavior |
| 1.8, pp. 32–34; Figure 4, Table 7 | Primary actors and use case groups | Role/service mapping below |
| 1.9, pp. 34–43; Figures 5–12 | AD-00, AD-01–AD-05 and two metafunction views | Action and responsibility mapping below |
| 1.10, pp. 44–45; Figure 13 | UC.1 activity view | Evidence dependency chain below |
| 1.11, pp. 46–48; Figure 14 | UC.1 sequence; report summary names SD-UC1-COMPLETE | Ordered request, inference, risk, persistence and guidance interactions |

## Use cases and action diagrams

| Role / interface | Use cases from Section 1.8 | Action model / report pages |
| --- | --- | --- |
| Driver / Personal User — I1 | Obtain Road Perception and Risk Guidance (UC.1); Review Vehicle Trajectory Prediction; Review Passability Guidance; Review Scene Risk Summary | AD-01, pp. 36–37: authenticate, verify vehicle, select media, analyze, store and present |
| Automotive Enterprise — I2 | Manage Vehicle Records; Review Vehicle Perception Analytics; Review Anomaly Trends | AD-02, pp. 37–38: inspect authorized evidence, create and track review, receive decision, publish approved notice |
| Researcher — I3 | Inspect Difficult Perception Cases; Compare Perception Model Performance; Evaluate Perception Model Performance | AD-03, pp. 38–40: select approved evidence/configuration, compare baseline, submit candidate version |
| Reviewer — I4 | Review Flagged Perception Results; Record Human Review Feedback | AD-04, pp. 40–41: inspect assigned evidence, record separate decision and feedback |
| Platform Administrator — I5 | Manage Users and Role Access; Administer Platform Resources; Review Platform Data Quality | AD-05, pp. 41–42: authenticate, validate changes, manage records/resources and inspect audit/failure evidence |

AD-00 connects the role workflows through the same analysis record. Figure 11's platform metafunction groups responsibilities; it does not require every role to execute in sequence. Figure 12's road-perception metafunction is Select Vehicle and Road Scene → Submit Analysis Request → Analyze Perception → Evaluate Road-Area Risk → Present and Review.

The UC.1 activity view allocates actions to Driver / Personal User, Interaction and Orchestration Service, Perception and Tracking Engine, and Trajectory and Risk Engine. The sequence view uses Driver / Personal User, DriveScope Live Platform, Perception Model Service, Perception and Risk Engine, and an optional Researcher / Reviewer. These are different behavioral views, not additional context actors or proof of a deployed service topology.

The shared dependency chain is authorized vehicle/scene context → confirmed request → perception evidence → supported risk interpretation → recorded analysis → guidance and optional authorized follow-up. The sequence includes user confirmation/analysis consent before invocation and scene confirmation before risk evaluation. Persistence failure prevents a complete mission episode.

## Assumptions to validate

Identifiers A1–A13 below are assumption IDs from Table 3, distinct from context IDs A.1–A.8.

| Assumption | Validation obligation from the report |
| --- | --- |
| A1 — permitted, usable media | Verify provenance, format and quality; reject unsuitable media |
| A2 — temporal evidence | Compare sequential and single-frame inputs; expose motion limitations |
| A3 — correct associations | Test valid, invalid and cross-enterprise associations |
| A4 — access separation | Test assigned access, denied access and enterprise isolation |
| A5 — structured, versioned analysis | Inspect schema, version, metadata and failure outputs |
| A6 — prototype compute feasibility | Measure processing time, resources and representative failures |
| A7 — external service compatibility | Simulate unavailable or changed services |
| A8 — evidence continuity | Test storage, retrieval, identity and storage-failure recovery |
| A9 — user understanding | Ask users to explain results, uncertainty and next actions |
| A10 — enterprise follow-up | Demonstrate scenario-based investigation and documented action |
| A11 — independent review | Verify append-only human decisions preserve original evidence |
| A12 — approved research reuse | Retrieve permitted evidence with model and review context |
| A13 — controlled model evolution | Compare a candidate against a baseline and verify rollback |

## Life-cycle responsibilities

Acquisition establishes a feasible integrated scope and permitted resources. Deployment establishes authorized users, associations, configurations, and the evidence workflow. Operation preserves attributable records and conditional cross-role handoffs. Support restores services without losing identities and controls model changes so historical results remain interpretable. Retirement resolves or transfers open cases, accounts for retained/exported/archived/deleted evidence, and removes obsolete access and service credentials.

The integrated platform is the report's preferred qualitative solution class. A media-analysis application is a defensible reduced first increment if authorized evidence sharing cannot be demonstrated within available resources. No validated numerical comparison of alternative costs or performance is supplied.

Prototype media limits, retention periods, acceptable latency, throughput, model-quality thresholds, and experiment tolerances must be declared before validation. The report supplies intended behavior and preliminary criteria, not measured performance or an implementation completion claim.
