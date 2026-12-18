# Reproduce the Chapter 13 submission

## Source and environment

The fixed application delivery is 8b7e7461ded4207b75f60f5cf116ea12b222943f on ch13/integration-evidence. Clone directly from GitHub and check out this commit. Later documentation-only commits may carry this revised guide without changing its fixed application target. The supported locked environment is Apple Silicon macOS, CPython 3.9.6, Java 17, Maven 3.9, Node 24 and npm 11. Install Ollama and Google Chrome for the real-model browser demonstration. The Python lock is platform-specific.

## 1. Download and install (terminal A)

```bash
git clone --branch ch13/integration-evidence --single-branch https://github.com/sysen5151-fall2026/Team10.git
cd Team10
git switch --detach 8b7e7461ded4207b75f60f5cf116ea12b222943f
git rev-parse HEAD
/usr/bin/python3 -c 'import platform; assert (platform.machine(), platform.python_version()) == ("arm64", "3.9.6"), "Expected Apple Silicon and CPython 3.9.6"'
/usr/bin/python3 -m venv worker/.venv
PY="$PWD/worker/.venv/bin/python"
"$PY" -m pip install -r docs/ch13/locks/macos-arm64-cpython39.txt
"$PY" -m pip check
(cd frontend && npm ci && npm run build)
mvn -B -f backend/pom.xml package
```

## 2. Start the model service (terminal B)

```bash
OLLAMA_HOST=127.0.0.1:11434 OLLAMA_NO_CLOUD=1 ollama serve
```

## Run the complete demonstration (terminal A)

```bash
ollama pull gemma3:4b
curl -fsS http://127.0.0.1:11434/api/tags
RUN="$(mktemp -d)"
IMAGE="$("$PY" -c 'from pathlib import Path; import ultralytics; print(Path(ultralytics.__file__).parent / "assets" / "bus.jpg")')"
"$PY" scripts/ch13/live_demo.py --worker-python "$PY" --input "$IMAGE" --correction 'A blue and white bus and pedestrians are visible. A single photograph cannot establish their motion.' --output "$RUN/live"
echo "Demo evidence: $RUN/live"
cat "$RUN/live/run.json"
```

## Demonstration behavior

Keep terminal B running. Leave ports 18381–18384 free. The driver starts the real worker, Java API, temporary H2 database, Vue frontend and headless Chrome; it exercises Driver login, vehicle selection, photo upload, YOLO/Gemma inference, automatic review, Reviewer correction and readback after restart. Inspect every step result in live/run.json and retain the service logs and screenshots. Record the installed Gemma digest from /api/tags; compare it with the archived campaign identity before claiming the identical model configuration. The primary input is the installed Ultralytics bus photograph with committed YOLOv8n weights. Empty-database seeding supplies demonstration users and a vehicle. Optional CLRNet, nuScenes and hosted providers are not required.

## 3. Optional Chapter 13 test verification (terminal A)

```bash
RUN="${RUN:-$(mktemp -d)}"
PY="$PWD/worker/.venv/bin/python"
"$PY" scripts/run_ms2_worker_campaign.py --input verification/dashboard-result.png --output "$RUN/campaign"
"$PY" -m pytest -v tests/test_functional_requirements.py worker/tests --junitxml="$RUN/python.xml"
"$PY" scripts/ch13/generate_worker_contract.py
"$PY" scripts/ch13/check_openapi_contract.py
mvn -B -f backend/pom.xml -Dtest=RealWorkerContractIT test
(cd frontend && npm test)
DRIVESCOPE_LLM_PROVIDER=local "$PY" scripts/ch13/test_false_answer_workflow.py --out "$RUN/quarantine"
"$PY" scripts/ch13/governance_workflow.py --source . --out "$RUN/governance" --interface-checks
echo "All evidence: $RUN"
```

## Evidence interpretation

The live directory records real YOLO/Gemma browser behavior. The quarantine directory records an intentionally incorrect provider response and its containment. The governance directory records release approval, replay, the 30-image workload and restart recovery. Generate the campaign and actual worker fixtures before their consuming tests; do not run Maven clean between fixture generation and RealWorkerContractIT. Use a new RUN directory for each campaign.

## Recorded campaigns and reproduction scope

The retained measurements at f4d250e and 0c8d527 remain historical test campaigns; the added lock and targeted tests originate at 378abf1 and are included in the fixed delivery above. Updating this guide does not assert a new execution of those tests. Existing evidence covers a fresh checkout/database/browser profile and a separate empty Python environment. A complete installation-to-demonstration record should retain the source revision, initial environment, dependency-install logs, seeding/model startup and run.json together. Local reproduction does not require another physical computer. For each new run, record its actual revision and model identity rather than copying historical results.
