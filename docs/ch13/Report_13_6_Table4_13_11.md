# §13.6 Interface verification

Team 10 checked all 15 native I² exchanges against four kinds of evidence. Format checks compared actual payloads with the field and unit contracts. Fault checks exercised missing, unauthorized, malformed and interrupted operations. Workload checks used recorded sizes and elapsed times. Responsibility checks traced the component that validated the input, retried the operation or persisted the failure. The initial evidence was collected at Git commit f4d250e4d9a31d11a3aa1209d17645e261388e59. The detailed register contains 60 PASS, 0 PARTIAL and 0 FAIL results. Each entry identifies its evidence and the reason for any remaining qualification.

The Java and OpenAPI consumers each met 33 expectations drawn from the same four real worker outputs and 29 mutations. The backend accepted a valid result of 900,000 characters at the backend boundary and the backend rejected 900,001 characters. Three transport timeouts reused one job identifier and exhausted the backend retry budget. A separate local provider fixture exercised a real 45.00-second read timeout, returned a safe failure and received exactly one request. A schema-valid but false red-car claim remained available only through the authorized review path. Its independent correction and original survived restart.

The reconstructed VR14.6 image workload used seed 515115 and thirty independently generated 320 × 240 PNGs in sequence. All thirty completed and returned valid results within 60 seconds. Elapsed time included upload, submission, polling and retrieval. Median latency was 0.140 s, p95 was 0.170 s and the maximum was 0.271 s. The exact one-sided 95% lower bound for this run was 0.904966. Separate MJPG and real-photo tests establish supported input behavior. On 6 December 2026 the team adopted single-workstation, single-operator classroom workloads for ten time/volume confirmations after reviewing the available measurements. All ten recorded workloads met the adopted conditions. Only the 30-image VR14.6 campaign carries its original 60-second per-image limit. Video wall time, warm-up time and HTTP measurements describe the recorded runs. No additional latency SLA was adopted.

## Table 4. Interface confirmation outcomes

| Interface | A · Format | B · Faults | C · Workload | D · Responsibility |
| --- | --- | --- | --- | --- |
| IF01 Perception Exchange | PASS | PASS | PASS | PASS |
| IF02 Scene Dynamics | PASS | PASS | PASS | PASS |
| IF03 Risk Exchange | PASS | PASS | PASS | PASS |
| IF04 Evidence Exchange | PASS | PASS | PASS | PASS |
| IF05 Review Evidence | PASS | PASS | PASS | PASS |
| IF06 Evaluation Evidence | PASS | PASS | PASS | PASS |
| IF07 Review Workflow | PASS | PASS | PASS | PASS |
| IF08 Model Release Gate | PASS | PASS | PASS | PASS |
| IF09 Access and Control | PASS | PASS | PASS | PASS |
| IF10 Perception Control | PASS | PASS | PASS | PASS |
| IF11 Risk Control | PASS | PASS | PASS | PASS |
| IF12 Evidence Lifecycle | PASS | PASS | PASS | PASS |
| IF13 Review Governance | PASS | PASS | PASS | PASS |
| IF14 Experiment Governance | PASS | PASS | PASS | PASS |
| IF15 Research Workflow | PASS | PASS | PASS | PASS |

# §13.11 Integration conclusions

The tested prototype enforces a published-model gate and persists a versioned experiment snapshot. Replay after a backend restart created a distinct linked result. Changes to the input or installed checkpoint prevented replay. Persisted evidence now supports logical archive, export of the original input and linked job results, and authorized deletion. In the exercised policy, an Admin decision includes a reason, expiry restricts ordinary access, an open review blocks deletion, and storage failure leaves an authorized deletion pending. A fresh JVM completed that deletion after the storage fault was removed. A separate forced termination left the interrupted job identifiable as FAILED and removed its incomplete result artifact. Review corrections remain separate from machine evidence.

The local browser completed the real YOLO and Ollama/Gemma workflow in 53.510 s. Twenty-two default Java tests, 34 Python tests with five nested subtests, and five Vue tests passed. The 33-case Java contract suite and OpenAPI used the same scenarios and are reported separately. These observations support the exercised classroom inputs and roles. The team accepted all ten remaining workload confirmations within the stated classroom scope. No online model edit was performed as part of this interface recheck.

The public course branch previously verified at d1da058 documents the earlier demonstration. This recheck used local commit f4d250e4d9a31d11a3aa1209d17645e261388e59. Follow-up code 0c8d527c782d7e8af5be4eef1e56c2e415c967e8 passed 24 Java tests, 32 worker tests, four functional tests and five Vue tests. Two pipelines replayed after restart. Five review corrections persisted with byte-identical original files. VR14.8 met its 100 positive and 100 negative cases, and the 200-response adapter workload had zero escapes. Publication of this revision requires a separate repository update.
