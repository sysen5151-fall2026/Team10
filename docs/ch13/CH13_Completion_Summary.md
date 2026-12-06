# Chapter 13 implementation and integration

**Requirement verification at d5041df.** Table 2 now records 22 of 31 requirements verified at prototype scope. The three new results cover media admission, administrative audit and retirement of the local installation. Reproduction commands, 20 media decisions, 36 administrative outcomes, and packaged HTTP runs are in the [verification record](../../evidence/ch13/requirement-closure/verification.txt). The current requirements are in the [consolidated crosswalk](consolidated_traceability.csv).

**Earlier interface verification.** Follow-up product 0c8d527c782d7e8af5be4eef1e56c2e415c967e8 has 60 PASS and 0 PARTIAL within the team-approved classroom workload scope interface confirmations and 19 verified prototype requirements out of 31. Previous full-stack evidence is pinned to f4d250e. See [the recheck, all 60 outcomes and outstanding criteria](CH13_Interface_Check_Results.md). The historical evidence below remains tied to its original revision.

The later delivery at source 378abf1 includes a tested macOS arm64 CPython 3.9.6 lock, named classroom-use supplier decisions and a native-model readback. Local verification passed 35 Vue tests, five targeted Java storage tests, and 36 Python tests with five subtests from the lock. The defect register contains 21 entries, 20 closed. See evidence/ch13/final-report-audit/.

## Earlier submission at d1da058

**Submission verification, 6 December 2026.** Final tested application and tests: `d1da058`. The complete backend, worker, browser, gate, replay and containment workflow was repeated at this revision. The evidence packaging revision is the commit containing this report. New logs are under `evidence/ch13/2026-12-06/`. The December 5 directory preserves the earlier baseline failures and the earlier qualification campaign.

| Verification | Observed result | Evidence under the December 6 directory |
| --- | --- | --- |
| IF08 model release | Unpublished job 400, premature publication 400, Driver approval 403. Reviewer approval and Admin publication succeeded. The second JVM returned the same release and actor history. | final/governance/run.json |
| IF14 experiment | Experiment 06f632c1-0911-4045-bcdc-8686a9effdc4 survived restart. Replay 6bd43e78-7202-4f44-88d2-72c7ee91b379 completed. Only elapsedSeconds and timing changed. Changed input and changed checkpoint each returned 400. | final/governance/original.json, replay.json and run.json |
| Real local browser workflow | Five checkpoints passed in 56.571 s. YOLO reported one bus, four people and one stop sign. Ollama/Gemma took 31.885 s. The original output and independent correction survived a fresh JVM. | final/live/run.json and its two screenshots |
| False-answer containment | Ten checkpoints passed in 16.551 s. A valid red-car claim on black pixels was retained for review and withheld from unverified consumer views. Driver correction was denied. | final/quarantine/steps.json |
| Regression and contract | 30 worker tests plus five nested subtests, four requirement tests, 20 Java regression tests and three Vue tests passed. Both Java and OpenAPI accepted or rejected the same 30 real-output and mutation cases as expected. | final/python.xml, final/regression-junit/, final/contract-java.log, final/openapi.log, regression/frontend-retest.log |
| Native model | Project 814 export dated 05:51:49 UTC contains 1,457 entities and 9,198 relationships. Every endpoint resolved. INT13, IF08 and IF14 contain the saved verification updates. All 31 SRD entries have direct stakeholder links. | model-audit.json |
| Interface coverage | 60 scoped confirmations across 15 interfaces. 36 scoped passes and 24 partial confirmations. Fault injection, workload scope and untested capabilities remain identified per row. | docs/ch13/interface_verification.csv |

The application ran in a fresh Git checkout with a new H2 database, storage and browser profile. Java and frontend dependencies were resolved from local caches. The worker used an isolated Python environment provisioned earlier. The host OS, Chrome, JDK, Maven, Node, Ollama and model store were shared. This establishes a same-host isolated application replay. A clean OS installation and independent operator run remain open.

The project Share panel listed instructor account kc2346 as Collaborator alongside four Owners. Evidence is in project-814-permissions.txt. Supplier acceptance requires the responsible person's name, date and decision on terms, costs, data handling and image rights. Three retained historical requests have archive pointers; individual approval or rejection remains unrecorded where indicated. IF14 evidence covers one real MS2 replay. Repeated LLM output equality, multi-user capacity and injected timeouts remain outside that measured scope.

The original public baseline is 0143042813483ed7f3c00f1e257f2e8b91df672d. The historical repair b55ab3f and protocol reference a2d7b64 were unavailable in the inspected repository history. The current gate and replay were implemented on the local submission branch. Existing user documents, screenshots and the CLRNet file-mode change remain outside the submission.

The defect register contains 12 entries. Ten are closed on the recorded fixes and retests. DEF-04 and DEF-05 remain partial. Primary causes are code (6/12), interface specification (3/12), requirements (2/12) and integration procedure (1/12). DEF-12 retains the failed TypeScript build and passing retest.

The current complete Chapter 13 report is Team10_Ch13_Integrated_Final.docx. The December 6 team decision and supporting evidence are in classroom_workload_acceptance.csv. Model-owner changes are itemized in innoslate_workload_sync.md.

Decision record, 6 December 2026: the team replied “确认按此课堂工作量验收” to the single-operator workload proposal. Durations and sizes are observations unless a pre-existing contract specifies a bound. Chapter_13_Report_Replacement.docx is the earlier d1da058-era document.
