# Innoslate-to-Implementation Traceability

For the current verification of 3.1.2, 3.5.5 and 3.6.7, see the [Chapter 13 requirement matrix](ch13/consolidated_traceability.csv) and its [local execution record](../evidence/ch13/requirement-closure/verification.txt).

This earlier crosswalk describes the November 2 export. The Chapter 13 [model reconciliation](ch13/divergence_records.md) identifies the subsequent snapshots and the requirements verified in each.

Baseline: [Team 10 Innoslate project 814](https://cloud.innoslate.com/cornell/p/814/dashboard), native export `innoslate-project-814-2026-11-02.xml`, the Team 10 Business and Mission Analysis, and the diagram exports in this repository. This crosswalk distinguishes **implemented**, **partial**, and **not implemented** behavior; a UI label alone is not verification evidence.

## Native XML baseline

| Property | Value |
| --- | --- |
| Export timestamp | 2026-11-02 19:13:32 |
| Innoslate schema | XSD 4.0; LML 4.95 |
| SHA-256 | `9a16531480109b826f9f50adb64ce816e756ce5ca7d5b6f5a99aabd6d0a69307` |
| Entity inventory | 1,270 entities; 150 Requirements; 516 Actions; 150 Assets |
| Model inventory | Updated native XML export |
| Traceability check | `python scripts/check_innoslate_traceability.py` |

The XML contains some legacy/duplicate presentation entities and unnumbered placeholders. Traceability is keyed by the stable model numbers (for example `SRD-1.4.3`, `A.0`, `UC.1.*`) rather than transient numeric database IDs.

## Diagram export register

| Export | Model content represented | Implementation anchor |
| --- | --- | --- |
| `drivescope_live_functional_context_icom__a0__diagram.png` | A.0 system context and boundary exchanges | `docs/context.md`, Spring controllers, role workspaces |
| `ad-00_overall_system_activity_action_diagram.png` | integrated cross-role activity | analysis → feedback/reviewer flag → review → research/notice workflow |
| `ad-03_researcher_activity_action_diagram.png` | researcher experiment activity | `/app/research-lab`, `ResearchLab.vue`, analysis jobs |
| `system_requirements_requirement_diagram.png` | top-level requirement decomposition | this crosswalk and `SPEC.md` |
| `system_requirements_spider_diagram.png` | requirement relationship overview | coverage/status tables below |
| `analysis_request_and_input_management_requirements_requirement_diagram.png` | authorization, vehicle/media input and request management | assets, vehicles, jobs controllers |
| `perception_and_risk_analysis_requirements_requirement_diagram.png` | perception, model status and qualified risk interpretation | YOLO worker, LLM adapter, analysis service |
| `results_and_user_guidance_requirements_requirement_diagram.png` | result presentation, limitations, feedback | Analysis, Driver Dashboard, Realtime, Reviews views |
| `evidence__review__and_research_requirements_requirement_diagram.png` | evidence continuity, independent review and research reuse | Review Workbench, Research Lab, ReviewController |
| `security__privacy__and_access-control_requirements_requirement_diagram.png` | role/organization/ownership control and protected evidence | Spring Security, access services, authenticated media endpoints |
| `operations__reliability__and_lifecycle_requirements_requirement_diagram.png` | status, retry, retention, audit and life-cycle concerns | job state machine, cleanup, migration backup, audit events |

The duplicate evidence/review PNG is retained because it came from the supplied export set. Both dated native XML snapshots are retained alongside the diagram exports.

## A.0–A.8 and I1–I8 implementation mapping

| Model element | Implemented interaction | UI / API | Primary code | Status |
| --- | --- | --- | --- | --- |
| A.0 DriveScope Live | authenticated orchestration, evidence, review and administration | `/app`, `/api/*` | `backend`, `frontend` | Implemented prototype |
| A.1 / I1 Driver | vehicle selection, upload/realtime request, guidance, history, feedback, notices | `/app`, `/app/realtime`, `/app/analysis`, `/app/reviews` | `DriverDashboard.vue`, `RealtimeFast.vue`, `AnalysisController`, `ReviewController` | Implemented |
| A.2 / I2 Enterprise | model/vehicle/VIN records, bindings, members, policies, approvals, audit | `/app/vehicles`, `/app/organization` | `Vehicles.vue`, `Organization.vue`, `VehicleController`, `OrganizationController` | Implemented prototype; trend analytics limited |
| A.3 / I3 Researcher | select evidence, run comparable pipelines, inspect review feedback | `/app/research-lab` | `ResearchLab.vue`, `AnalysisController`, research review endpoint | Implemented comparison workflow; candidate deployment planned |
| A.4 / I4 Reviewer | scene evidence, proactive flag, correction, decision, notice draft | `/app/review-workbench` | `ReviewWorkbench.vue`, `ReviewController` | Implemented |
| A.5 / I5 Administrator | users, roles, global records, LLM configuration, system overview | `/admin/*` | admin views/controllers, `AuditService` | Implemented prototype |
| A.6 / I6 Road Media Sources | validated image/video uploads and frame sampling from a local video selected in the browser | `/api/assets/upload`, `/app/realtime` | `AssetController`, `StorageService`, `RealtimeFast.vue` | Implemented for uploaded and selected files |
| A.7 / I7 Approved Model Services | versioned YOLO result and optional configured VLM result/status | `/api/jobs`, `/api/llm/*`, worker `/infer` | `AnalysisService`, `worker/server.py`, `llm_adapter.py` | Implemented adapters; production approval governance planned |
| A.8 / I8 Authorized Data Sources | optional local six-camera reference dataset browser/import | `/app/dataset`, `/api/datasets/*` | `DatasetController`, dataset services | Implemented for optional local mini dataset |

## Behavioral model mapping

| Model behavior | Implemented sequence | Evidence |
| --- | --- | --- |
| AD-00 overall activity | authorize → associate vehicle/media → analyze → persist → present → optional feedback/review/research/notice | workflow tests and role UI |
| AD-01 Driver | login → choose bound vehicle/media → select approved pipeline → run → see supported output/limitations → report issue | `BusinessWorkflowTests`, Analysis/Realtime UI |
| AD-02 Enterprise | manage fleet/model → inspect organization records → approve current notice revision → publish | vehicle and notice endpoints/tests |
| AD-03 Researcher | choose common evidence → run multiple pipelines → compare frames/time/objects/LLM/risk → attach research note | Research Lab and research endpoint |
| AD-04 Reviewer | inspect original scene and related runs → flag/claim → correct → decide → optionally draft notice | Review Workbench and review tests |
| AD-05 Administrator | authenticate → manage users/resources/configuration → inspect global status | admin endpoints and role tests |
| UC.1 | confirmed input → perception service → qualified interpretation → stored analysis → guidance | asset/job/result linkage; job status and failure persistence |

## Requirement-family coverage

| Requirement family | Implemented controls | Known gap / qualification |
| --- | --- | --- |
| Analysis request and input management | authentication, vehicle association, MIME/size/storage validation, job identity and explicit states | acquisition metadata and consent record are minimal |
| Perception and risk analysis | actual YOLO inference; optional structured VLM; directional evidence, visible cut-in cues, limitations | drivable-area, trajectory and risk functions remain partial as stated in SRD-1.2.2 through SRD-1.2.5 |
| Results and user guidance | boxes, counts, scene text, status, model version, uncertainty, realtime below-video output | result-state vocabulary remains partial as stated in SRD-1.3.2 |
| Evidence, review and research | original media/result continuity, scene-level review, separate correction, experiment comparison | research reproducibility record remains partial as stated in SRD-1.4.5 |
| Security, privacy and access control | BCrypt, opaque sessions, role/organization/owner checks, protected files, secret exclusion | audit coverage remains partial as stated in SRD-1.5.5 |
| Operations, reliability and lifecycle | bounded queue/retry, failure states, logs, request IDs, retention cleanup, audit, startup DB backup | remaining lifecycle gaps are stated in SRD-1.6.1 through SRD-1.6.7 |

## Exact SRD requirement crosswalk

| XML requirement | Code correspondence | Status / qualification |
| --- | --- | --- |
| SRD-1.1.1 Request Submission | authenticated upload and `POST /api/jobs`; Analysis and Realtime views | Implemented |
| SRD-1.1.2 Input Validation | multipart limits, MIME/extension/path checks, OpenCV decode failure | Partial: required acquisition metadata is minimal |
| SRD-1.1.3 Vehicle and Enterprise Association | `MediaAsset.vehicle`, organization snapshot, vehicle binding/access checks | Implemented for Driver requests; staff test assets may be unbound by design |
| SRD-1.1.4 Invalid Input Handling | API error responses and FAILED jobs retain explicit reason | Implemented |
| SRD-1.2.1 Road-User and Scene-Object Detection | actual YOLOv8n image/video inference with boxes/classes/confidence | Implemented prototype |
| SRD-1.2.2 Drivable-Area Estimation | conservative lane-boundary/road-corridor estimate returned with method, polygon and reason | Partial: the corridor can explicitly be `INSUFFICIENT_EVIDENCE` when visual evidence is inadequate |
| SRD-1.2.3 Trajectory Prediction | same-class image-plane tracking and short constant-velocity projection on consecutive video frames | Partial: only produced when the input has consecutive observations; sampled or isolated frames return `INSUFFICIENT_EVIDENCE` |
| SRD-1.2.4 Risk Assessment | structured VLM visual concern plus evidence-constrained visual-attention rules for road users | Partial: output is advisory visual attention, not a complete implementation of all available spatial and trajectory evidence |
| SRD-1.2.5 Confidence and Analysis Classification | YOLO confidence, job/LLM status, overall qualitative concern and limitations | Partial: no system-level calibrated confidence classifier |
| SRD-1.3.1 Result Presentation | Analysis, Driver Dashboard and Realtime result panels | Implemented for available prototype outputs |
| SRD-1.3.2 Low-Confidence and Incomplete-Result Warning | QUEUED/PROCESSING/COMPLETED/FAILED and LLM failure/limitations | Partial: XML's exact six-state vocabulary is not used one-to-one |
| SRD-1.3.3 Follow-Up Guidance | feedback types, review routing, notices and retry action | Implemented prototype |
| SRD-1.3.4 Advisory-Only Boundary | UI/docs wording; no actuation endpoint | Implemented |
| SRD-1.4.1 Evidence Record | media → vehicle/org → job/model/version/result → review linkage | Implemented prototype |
| SRD-1.4.2 Human Review Access | authenticated original media, related scene jobs, reviewer workbench | Implemented |
| SRD-1.4.3 Review Assessment Record | separate `ReviewCase` correction/decision/reviewer fields; original result unchanged | Implemented |
| SRD-1.4.4 Insufficient-Evidence Review Outcome | explicit `INSUFFICIENT_EVIDENCE` review decision, rationale and `UNKNOWN` correction | Implemented prototype |
| SRD-1.4.5 Research Reproducibility | same asset, pipeline/model version, timing/count/risk comparison | Partial: experiment ID/config snapshot is UI-session based, not a dedicated persisted entity |
| SRD-1.5.1 User Authentication | BCrypt and server-side expiring opaque sessions | Implemented prototype |
| SRD-1.5.2 Role-Based Authorization | Spring Security plus controller/business access checks | Implemented |
| SRD-1.5.3 Enterprise Data Isolation | organization and vehicle ownership filters; cross-org tests | Implemented prototype |
| SRD-1.5.4 Media Privacy Protection | authenticated content endpoint, assignment/role/organization checks | Implemented; no automatic anonymization |
| SRD-1.5.5 Administrative Audit Logging | actor/action/time/resource/detail audit events | Partial: outcome is implicit in recorded successful events; denied attempts are request logs, not all audit events |
| SRD-1.5.6 Protected-Record Modification Control | no public delete endpoints; role-scoped update workflow; versioned approvals | Implemented for exposed prototype operations |
| SRD-1.6.1 Analysis Status Management | job state machine and explicit failures | Partial: maps to operational states but not XML's exact status set |
| SRD-1.6.2 Failure Recovery | bounded retry, preserved job/request IDs, startup incomplete-job handling | Partial: storage recovery/reconciliation is limited |
| SRD-1.6.3 Evidence Retention State | temporary expiry and per-organization retention timestamps | Partial: no explicit per-record disposition-state enum |
| SRD-1.6.4 Controlled Evidence Disposition | retention cleanup and audit foundations | **Not fully implemented**: no authorized archive/export/delete decision workflow |
| SRD-1.6.5 External-Source Provenance | dataset version, model key/version/hash and provider status | Partial: permitted-use conditions are documentation, not a complete registry |
| SRD-1.6.6 Service Support Information | analysis ID, state, error, review reason and audit/request logs | Partial: responsible-function routing is not a dedicated support record |
| SRD-1.6.7 Lifecycle Transition and Access Revocation | disabled-user/session rejection and logout revocation | Partial: formal retirement evidence inventory and service-credential closure remain |

## N01–N21 evidence index

| Need IDs | Current evidence | Coverage |
| --- | --- | --- |
| N01, N03, N04 | end-to-end driver/vehicle/media/job/result linkage; readable guidance; organization attribution | Partial validation—workflow exists, required human sample counts not executed |
| N05, N06 | organization-visible records and review evidence | Partial—recurrence/maintenance-specific analytics limited |
| N07 | reviewer scene evidence, independent corrections and decisions | Implemented workflow; five-case acceptance run remains |
| N08 | common-evidence multi-pipeline comparison and recorded parameters/results | Implemented prototype; declared metric tolerance and candidate registry remain |
| N09 | actor/action/time/resource audit events for sensitive changes | Implemented workflow; 10-change acceptance run remains |
| N10, N13 | explicit failures, bounded retries, request/job identity, startup recovery handling | Partial; required availability/recovery acceptance evidence has not been run |
| N11, N14 | authorization tests and authenticated evidence access | Implemented prototype; not a security certification |
| N12, N16, N18 | local model hash/version and documented optional dataset | Partial; full license/condition registry and compliance approval remain |
| N15 | temporary and organization retention states/cleanup | Partial; archive/export/deletion reconciliation remains |
| N17 | advisory wording and no actuation interface | Implemented boundary |
| N19 | documented value proposition and demonstrable integrated prototype | Requires stakeholder evaluation |
| N20 | driver/reviewer/researcher/enterprise routing | Implemented prototype; 10-case routing acceptance run remains |
| N21 | account disable/session rejection building blocks | Partial; formal transition/retirement checklist remains |

## Synchronization rule

An implementation change is traceable only when its model identifier, UI/API behavior, code anchor, status, and verification evidence agree. When a native XML export becomes available:

1. export the complete Innoslate project without renumbering entities;
2. add the dated XML and current diagram images under `docs/innoslate-exports/`;
3. compare entity names and relationships with this file, `SPEC.md`, and `docs/context.md`;
4. resolve differences explicitly as implementation changes, model changes, or planned gaps;
5. run backend, frontend, and worker verification before committing.
