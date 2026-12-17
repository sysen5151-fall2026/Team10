# MOP.1 timing evidence

Run `python3 scripts/check_mop1.py` from the repository root with Python 3.10 or later. Only the standard library is needed.

| Workflow | Innoslate Project 814 | Runs | Mean (s) | P95 (s) |
|---|---|---:|---:|---:|
| Sequential | [MS1 / 333273](https://cloud.innoslate.com/cornell/p/814/database/entity/333273) | 100 | 2.2386 | 2.8205 |
| Parallel | [MS2 / 333274](https://cloud.innoslate.com/cornell/p/814/database/entity/333274) | 100 | 2.0470 | 2.6127 |

The two files contain only numeric timings from the December Monte Carlo runs. Each numbered column is an Innoslate action ID. Durations are milliseconds. The final column is the exported elapsed time. To regenerate, join the arrays in `events.actionDurations.raw` by iteration with `events.simDuration.raw`, sorting action IDs numerically.

MS1 sums all actions. MS2 uses the longer of detection (307142) and area estimation (307143) before adding the join (307147), risk and presentation. The check recomputes each total, the sample standard deviation and the nearest-rank 95th percentile. See final report §6.1, Tables 18–20.

Both scenarios assume preselected media. The 90/10 division of the perception workload is an engineering assumption. The modeled 8.56% reduction describes these archived simulations. Product acceptance uses the separately measured 30 video trials in Figure 31. For a new campaign, preserve this snapshot and review updated artifact IDs and reference statistics together.
