# Schema-valid wrong-answer integration evidence

The clean release run used code commit `49fe2cb77758616c9cf798c552558d4715f1e843`, a real YOLO worker, the production model adapter, two successive Spring JVMs and the same file-backed H2 database. A private loopback provider answered one genuine adapter HTTP request containing a JPEG of the all-black 320 × 240 input. It returned a schema-valid claim that a red car was visible and rated it HIGH. Its response is a deliberate test stimulus. The separate live-model campaign documents actual model behavior.

The test `test_schema_valid_false_answer_provider_to_restart` passed all ten workflow checks in 23.840 seconds including service startup, shutdown and restart. Job `3c5ba633-51c9-40e7-88ae-79927489e738` retained the exact provider response for review with `UNVERIFIED` status. Review `08c7949a-a5e9-45cb-a9cc-aea6b17bc3c7` was created automatically. A Driver correction request returned 403. The Reviewer stored a separate UNKNOWN correction. Both the original result and the complete review matched their earlier values after reopening the database. The Driver and Researcher job view, download and related-scene responses withheld the unverified text and risk. The Vue component test for the comparison table is in the frontend regression suite.

[Step-by-step index](final/step_index.csv) · [Checks, HTTP request IDs and timings](final/steps.json) · [Exact stimulus](final/provider-response.json) · [Reviewer result](final/reviewer-original.json) · [Restored correction](final/review-after-restart.json)

## Failure and revision history

| Evidence | Software under test | Observation |
| --- | --- | --- |
| [Baseline adapter replay](baseline-immutable-replay.txt) | Adapter extracted from `0143042813483ed7f3c00f1e257f2e8b91df672d` | The new external regression reached COMPLETED on the false claim, then failed on the missing verification state. |
| [Untouched baseline workflow](baseline/steps.json) | Same public commit, including the original Java and Python code | Job `02b565bd-6f6b-41de-a51c-1977c48cf7cb` failed the backend trajectoryPrediction validation. The raw claim did not reach the end-user job result on this run. |
| [Diagnostic workflow](trajectory-only/steps.json) · [Driver response](trajectory-only/observed-driver-job.json) · [Review list](trajectory-only/observed-automatic-reviews.json) | Same public adapter and backend JAR. Only the worker trajectory envelope was changed using [this patch](diagnostic-trajectory-only.patch). | Job `bf628d48-a042-4e3e-847a-d9f2628b846c` completed with zero detections. The Driver received the false red-car claim and HIGH risk as an ordinary answer. The review list for the job was empty. |
| [Development readiness failure](development-local/steps.json) · [backend log](development-local/backend-before.log) | Modified working tree during repair | A fresh backend returned healthy before its demo accounts were initialized. The first login returned 401. The deterministic Spring readiness regression also checks the transition back to refusing traffic. |
| [First committed repair](faa1993/steps.json) | `faa1993806aead151c332f225b3b328baf2aabfa` | Ten checks passed, including same-record readback after JVM restart. |
| [Worker-token repair](3299306/steps.json) | `32993064abf4e388d93a581134fb83e71e8e923e` | Ten checks passed after the first-start token fix. |
| [Final release](final/steps.json) | `49fe2cb77758616c9cf798c552558d4715f1e843` | Ten checks passed with a clean tracked tree. Logs include UTC timestamps and local server timestamps across the December 5–6 evidence campaign. |

The historical runs used the release regression with an [external harness adjustment](baseline-harness.patch) that waited for the last seeded account and captured responses before asserting. The earlier baseline and trajectory-only attempts in the two `*-early-login` directories stopped during account initialization. The `development` attempt stopped when the sandbox denied loopback binding. The `development-ready` run passed with uncommitted sources and is retained for chronology. A field named `gitHead` in a development run identifies its parent revision. Only the clean runs in `faa1993`, `3299306` and `final` are evidence for the corresponding release code.

## Interpretation

This test verifies conservative handling of a known false response and separation of the original from Reviewer-entered corrections. The system does not automatically determine whether a generated claim is true. A file-backed database restart establishes readback for this job and review. The Reviewer account is a seeded application role exercised by the automated test. No student or other human reviewer is attributed to this run.
