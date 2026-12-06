# Prospective rerun of the ten classroom workload checks

**Purpose.** The ten time-and-volume criteria in `classroom_workload_acceptance.csv` were set after the 5–6 December measurements. This procedure fixes the same criteria *before* a new run, so the new results can be reported as measured against prespecified criteria.

## Order matters

1. **Commit the criteria first.** Add `docs/ch13/workload_criteria_prespecified_2026-12-06.csv` and this file to `ch13/integration-evidence` in their own commit. Do not change the `pass_criterion` column after this commit. Write that commit hash into the `criteria_committed_in` column in a later commit, or record it in the results table below.
2. **Then run the checks** on a clean checkout of `ch13/integration-evidence` at or after the application delivery 505e00d. The workflow `.github/workflows/workload-rerun.yml` runs exactly these commands on a GitHub-hosted Ubuntu runner and uploads the output folder as the `workload-rerun` artifact; it is added in a commit after this file. The equivalent local commands are:

```bash
OUT=evidence/ch13/2026-12-06-prospective; mkdir -p "$OUT"
PY="$PWD/worker/.venv/bin/python"

# IF01, IF06, IF08, IF14: serial 30-image campaign, release decisions, replay after restart
mvn -B -f backend/pom.xml -DskipTests package
"$PY" scripts/ch13/governance_workflow.py --source . --out "$OUT/governance" --interface-checks

# IF01 (inference probe), IF10 (worker start), IF11 (provider config)
"$PY" scripts/ch13/measure_worker_interfaces.py > "$OUT/worker-probes.json"

# IF09, IF12, IF13: role/context visibility, governed disposition, audit listing
mvn -B -f backend/pom.xml -Dtest=InterfaceConfirmationTests test | tee "$OUT/maven.log"

# IF15: research view keeps job identity through a polling interruption
(cd frontend && npm test) | tee "$OUT/vue.log"
```

3. **Record results.** For each interface, fill `rerun_commit`, `rerun_date`, `observed` and `result` (PASS/FAIL) from the output files, judged only against the committed `pass_criterion`. Commit the outputs and the filled CSV together.
4. **Report.** Send the filled CSV and the output folder. §13.6 will then report these ten checks as measured against criteria fixed before the run, with the earlier retrospective results kept as history.

## Results

| Interface | Criterion committed in | Rerun commit | Date | Result | Run by |
|---|---|---|---|---|---|
| IF01 | | | | | |
| IF06 | | | | | |
| IF08 | | | | | |
| IF09 | | | | | |
| IF10 | | | | | |
| IF11 | | | | | |
| IF12 | | | | | |
| IF13 | | | | | |
| IF14 | | | | | |
| IF15 | | | | | |

If any check fails, report it as FAIL with the observed value; do not edit the criterion.
