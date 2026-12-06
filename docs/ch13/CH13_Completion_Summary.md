# Chapter 13 submission

**Tested implementation** `49fe2cb77758616c9cf798c552558d4715f1e843`  
**Submission reference** `ch13/integration-evidence`; the evidence and report commit directly follows the tested implementation. Resolve its exact packaging SHA with `git rev-parse ch13/integration-evidence`.  
**Campaign** December 5–6, 2026, America/New_York. The evidence folder uses the start date. The final live run occurred December 6.

## What passed

| Release check | Observed result |
| --- | --- |
| Python worker and requirements | 34 named tests and 5 nested subtests passed |
| Java application | 20 default Maven tests passed. The backend packaged successfully |
| Vue | 3 behavior tests passed and the production build succeeded |
| Worker output transport | Java and OpenAPI each agreed with 30 expectations. Four actual output envelopes span regular/MS2 mode and available/insufficient trajectories. Twenty-six cases independently mutated those outputs. The 3 targeted worker regressions overlap the Python suite |
| Semantic fault containment | 1 real worker/API/H2 workflow, 10 checkpoints passed, 23.840 s. Only provider I/O was simulated |
| Live browser | 1 real YOLO/Gemma/Chrome/H2 workflow, 5 checkpoints passed, 55.598 s. The local adapter call took 30.300 s |
| Real MS2 HTTP job | 1 persisted job passed file/API comparison and restart readback, 17.7361 s including service startup |
| Repeated measurements | 30/30 valid MS2 records on a 1440 × 1013 PNG. Min/median/max worker wall times were 0.196182 / 0.284548 / 0.419769 s. Four separately instrumented worker boundary probes passed |

The final suites listed above recorded zero failures. Different rows count different units. Each set of 30 contract expectations was checked against two consumers, and campaign repetitions are repeated measurements of one input. [Regression output](../../evidence/ch13/2026-12-05/regression/execution.json) · [Contract measurements](../../evidence/ch13/2026-12-05/contract/final/measurement-check.json)

## Evidence that changes the report conclusions

**Baseline and repair.** Public baseline `0143042813483ed7f3c00f1e257f2e8b91df672d` was present locally and on both remote main branches. Neither local refs/objects nor fresh remote histories supplied `b55ab3f674d546f7bcb462c04826b7452c671a79` or the short protocol revision `a2d7b64`. Fetching the full repair hash directly from either remote failed. The new branch preserves the local trajectory-method change and incorporates newly tested fixes. A commit author or a report statement cannot supply the missing execution history. [Remote checks](../../evidence/ch13/2026-12-05/history/remote-object-check.txt) · [Pre-existing patch](../../evidence/ch13/2026-12-05/history/preexisting.patch)

**Known false answer.** The exact public stack failed Java trajectory validation before it could display the false claim. A method-only diagnostic let the unchanged public adapter/backend expose the red-car answer to the Driver and create zero review cases. The release test exercised the same all-black image through the real adapter, worker, API and file-backed H2. A Driver correction received HTTP 403. A Reviewer correction remained separate, the original survived restart, and the research view excluded the generated claim. Release job `3c5ba633-51c9-40e7-88ae-79927489e738`, review `08c7949a-a5e9-45cb-a9cc-aea6b17bc3c7`. This establishes containment of a known false claim. Semantic accuracy requires independently labeled scenes. [Before and after](../../evidence/ch13/2026-12-05/quarantine/README.md) · [Per-step inputs, expectations and outcomes](../../evidence/ch13/2026-12-05/quarantine/final/step_index.csv)

**Local model and browser.** A seeded Driver selected DS-A1001 and uploaded the 810 × 1080, one-frame bus photograph. Actual YOLO output and a local Ollama Gemma response completed under job `1a42af25-318a-4d49-b748-f3863cdb80df`, request `9da32f00-4f97-499b-89a6-aa22fdda5b32`. The Driver saw COMPLETED, UNVERIFIED and the independently labeled rule-based attention. The Reviewer saved a correction under `4ebcd611-303e-4cb5-8929-b2ceccdb3db5`. The new JVM returned the same original and separate correction. The case remained OPEN after saving the annotation. The browser was automated under the seeded roles. No student or named human reviewer is attributed to that action. [Recorded run](../../evidence/ch13/2026-12-05/live/final/run.json) · [Driver screenshot](../../evidence/ch13/2026-12-05/live/final/driver.png) · [Reviewer screenshot](../../evidence/ch13/2026-12-05/live/final/review-after-restart.png)

**Independent Python install.** A fresh Python 3.9.6 virtual environment resolved the primary five pinned dependencies, passed pip check, and ran the same bus image through the release worker. Seven identity and inference checks passed. It loaded the matching native OpenCV binary and YOLO checkpoint. This separate install did not run the browser/Gemma workflow. [Fresh environment](../../evidence/ch13/2026-12-05/configuration/clean-python/initial-inference.json)

**Contract, startup and measurement.** Both YOLO modes now validate their provenance and trajectory metadata. Real MS2 job `5ad56afc-431c-4612-95e3-f8b8a1a953f1` survived restart. The worker cache differentiates model keys, readiness waits for application startup and concurrent first-time worker imports share an atomically published credential. The recorder decodes and hashes its input. The campaign test creates its own output. [HTTP readback](../../evidence/ch13/2026-12-05/contract/final/ms2-http/run.json) · [Defects](defect_register.csv)

## Rubric and outstanding decisions

| Area | Covered evidence | Remaining scope |
| --- | --- | --- |
| Requirements and allocation | 31 rows: 12 verified for stated prototype scope, 18 partial, 1 planned. Reverse inventory covers 102 runtime/support paths and 15 verification utilities | Confirm direct stakeholder relation for SRD-1.6.7 and acceptance criteria in the partial/planned rows |
| IF01–IF15 | 60 confirmations: 30 scoped passes, 25 partial, 5 unimplemented. Timings identify the measured boundary | IF08 release gate and durable IF14 ownership, full fault/state matrices and unmeasured workloads |
| Defects | 11 recorded, 9 closed on current retest. Primary causes: 5 code, 3 interface specification, 2 requirements, 1 procedure | DEF-04 exact modeled-state acceptance and DEF-05 supplier/portability acceptance remain partial |
| Model | D1–D9 reconciled against the Nov 22 export. All 9,568 relationship references resolve | Project owner to supply authenticated post-INT13 export, verify both missing graphical exchanges, update relations, and confirm instructor access |
| Supply | 11 primary records, 5 optional records. Code, weights and runtime digest are distinct. Exact input, YOLO, Gemma-model and projector hashes retained | Team to confirm applicable YOLO/Gemma terms, original image rights for distribution, and named technical/terms decisions as appropriate |
| Historical provenance | 12 chapters covered. Two dated Chapter 1 prompt summaries, retained artifacts, one named milestone evaluation; separate Dec 6 Codex review | Supply contemporaneous prompts, decisions, dates or reviewer records for remaining gaps if available |
| Release | Independent source checkout and fresh DB/profile. Maven/npm dependencies resolved through isolated caches. Separate fault-injection and real-model runs | Full repeat on another machine, human acceptance and consent to any external submission remain outside this local release |

## Retained failures and working state

The red evidence includes **6 of 30 Java contract expectations** and **18 of 30 OpenAPI expectations** unmet on the old baseline, the clean campaign's missing-file failure, incorrect dimensions in all 30 old measurement rows, the cache identity mismatch, starting before account seeding and the first-start credential race. An initial live rehearsal timed out at PROCESSING. Its root cause was unresolved. A later Driver screenshot exposed an incorrect pending-version label. The final release browser test checked the corrected display. Environmental bind and offline dependency failures are labeled in their logs. [Contract chronology](../../evidence/ch13/2026-12-05/contract/run-notes.md) · [Rehearsal output](../../evidence/ch13/2026-12-05/live/development/run.json) · [Current code review](current_code_review.md)

The original local main branch and both remote histories stayed at their inspected revisions. The existing executable-bit change in CLRNet config.py, the three existing project documents, verification/pages/ and verification/project-running.png remain outside the submission. The trajectory-method edit in worker/server.py is included in the tested code. [Working-state record](../../evidence/ch13/2026-12-05/history/residual-local-status.txt)

## Delivery files

[English replacement text and editable tables for Word](Chapter_13_Report_Replacement.docx) · [Clean build and demo](clean_build_and_demo.md) · [Requirement crosswalk](consolidated_traceability.csv) · [Interface confirmations](interface_verification.csv) · [Defect register](defect_register.csv) · [D1–D9 and model-owner changes](divergence_records.md) · [Supply](supply_register.csv) · [Optional supplies](supply_optional.csv) · [Chapters 1–12 provenance](provenance_ch1_ch12.csv) · [Evidence manifest](../../evidence/ch13/2026-12-05/evidence_manifest.json)
