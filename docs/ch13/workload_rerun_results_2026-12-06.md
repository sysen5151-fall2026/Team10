# Prospective workload rerun: results (6 December 2026)

- **Criteria fixed before the run:** `docs/ch13/workload_criteria_prespecified_2026-12-06.csv`, committed in 5b03817 (5b03817c84cdbbfc79434875690fa14ee1146493). The file has not changed since.
- **Run:** GitHub Actions workflow `workload-rerun`, run #4, https://github.com/sysen5151-fall2026/Team10/actions/runs/47700645994, on commit 4b250b3 (4b250b35202faa5b24e1c598691adee60ebd0a9a), Ubuntu runner, Python 3.11, JDK 17, Node 24. Started from the account of Yirui Chen.
- **Outputs:** artifact `workload-rerun` of that run (folder `evidence/ch13/2026-12-06-prospective/`).
- **Result:** 10 of 10 checks PASS against the committed criteria. Per-check observations: `workload_rerun_results_2026-12-06.csv`.

## Run history

| Run | Commit | Outcome | Cause and action |
|---|---|---|---|
| #1 | b2ccb71 | governance step failed; later steps not run | `assert published in releases` failed after the backend restart. The harness compared the whole release record from the publish response with the record read back. |
| #2 | 822908c | governance step failed; other three steps passed | Diagnostic output showed the only difference was `publishedAt`: `.961121609` (response, nanoseconds) vs `.961122` (H2 readback, rounded to microseconds). Recorded as DEF-23. |
| #3 | 6afccf6 | all four steps passed | Harness compares at H2's rounded microsecond value and keeps the differing fields in `run.json`. IF01 three-frame clip not yet exercised. |
| #4 | 4b250b3 | all five steps passed | Added `scripts/ch13/clip_probe.py` so IF01 is exercised as written (Driver-submitted three-frame clip). This run is the reported result. |

No pass criterion was edited at any point. Application code was not changed by these runs; only the test harness and workflow were.
