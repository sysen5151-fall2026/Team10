# Reproduce the Chapter 13 submission

Use the code commit recorded in CH13_Completion_Summary.md or its evidence-only descendant. Clone the submission branch or transfer it using a Git bundle when the course remote still points at the public baseline. Run commands from the repository root unless a command changes directory. Use a scratch clone for a demo. The Java service creates demo accounts and a vehicle in an empty H2 database. The integration drivers create fresh databases and storage directories for each invocation.

## Dependencies and data

Use Java 17, Maven 3.9, Node 24 and npm 11. Install FFmpeg and make ffprobe and ffmpeg available on PATH for media validation and its fixtures. The input matrix used FFmpeg 7.1.1. The exercised machine and complete Python package inventory are in the evidence configuration directory. The worker uses native wheels for PyTorch and OpenCV. For the primary CPU path on macOS install the worker in a virtual environment. On Linux install the matching CPU torch and torchvision wheels first from the official CPU index. The repository CI workflow documents the extra build steps for optional CLRNet. The primary test uses Ultralytics' bundled bus photograph, the committed YOLOv8n checkpoint and the built-in vehicle. It has no nuScenes download prerequisite.

```sh
# The fresh macOS run used /usr/bin/python3 (3.9.6) on arm64.
/usr/bin/python3 -c 'import platform; assert platform.machine()=="arm64" and platform.python_version()=="3.9.6"'
/usr/bin/python3 -m venv worker/.venv
worker/.venv/bin/python -m pip install -r docs/ch13/locks/macos-arm64-cpython39.txt
worker/.venv/bin/python -m pip check
(cd frontend && npm ci)
mvn -B -f backend/pom.xml package
```

The full application regression and live Gemma demonstration used the existing worker environment. An additional source-commit replay installed the five primary Python packages in a new virtual environment with user and system site packages excluded. Its CPU YOLO pass on the 810 × 1080 bus photograph returned one bus, four persons and one stop sign. PyTorch 2.8.0, Ultralytics 8.4.155 and the loaded OpenCV 4.10.0 matched the original configuration. Both environments contained overlapping OpenCV wheel metadata. In both, the native library matched the headless 4.10.0.84 RECORD. The fresh run also passed pip check. Exact commands, resolved versions and binary hashes are in evidence/ch13/2026-12-05/configuration/clean-python/. Maven and npm resolved dependencies into fresh caches. See the supply register for model terms and outstanding team approvals.

## Tests and campaign order

Use new output directories to preserve each run. The measured campaign below uses an explicitly named tracked image. Its metadata includes the decoded dimensions and SHA-256. The standalone campaign test also creates its own input records in an empty temporary directory before exercising its assertions.

```sh
RUN=$(mktemp -d)
PY=worker/.venv/bin/python
"$PY" scripts/run_ms2_worker_campaign.py --input verification/dashboard-result.png --output "$RUN/campaign"
"$PY" -m pytest -v tests/test_functional_requirements.py worker/tests --junitxml="$RUN/python.xml"
"$PY" scripts/ch13/generate_worker_contract.py
"$PY" scripts/ch13/check_openapi_contract.py
mvn -B -f backend/pom.xml -Dtest=RealWorkerContractIT test
mvn -B -f backend/pom.xml package
(cd frontend && npm test && npm run build)
DRIVESCOPE_LLM_PROVIDER=local "$PY" scripts/ch13/test_false_answer_workflow.py --out "$RUN/quarantine"
"$PY" scripts/ch13/governance_workflow.py --source . --out "$RUN/governance"
"$PY" scripts/ch13/audit_model.py
```

The Java integration test reads the outputs written under backend/target/worker-contract. A clean operation between generation and consumption removes the fixtures. Standard Maven unit/integration suites and this explicitly selected IT have separate JUnit reports. The false-answer test starts an authenticated real worker, a Java API and H2. Its provider is a local fixture. Its logs identify the steps, job, review, readback and authorization decision.

## Live YOLO and Gemma demonstration

Install the local Ollama executable, then start it in another terminal. If the model is already in a project-local model store, set OLLAMA_MODELS to that directory before starting. Inspect the actual tag digest returned by the runtime. If installing the model for the first time, have the responsible team member review the supplier's terms and obtain the intended model through Ollama. The reviewed release configuration, checkpoint hash, projector hash and runtime tag digest are in configuration/weights.json and configuration/ollama-tags.json under the evidence directory.

```sh
OLLAMA_HOST=127.0.0.1:11434 OLLAMA_NO_CLOUD=1 ollama serve
# In a second terminal, if the model is missing
ollama pull gemma3:4b
curl -fsS http://127.0.0.1:11434/api/tags
```

Set local Ollama and gemma3:4b in the Administrator LLM configuration if your checkout already has a different provider configured. Start from the repository root. A local Chrome installation is required. Set --chrome to its executable if it is outside the default macOS or Linux location. The evidence driver launches the worker on 18382, the packaged Java application on 18381, Vite on 18383 and Chrome DevTools on 18384. It starts and stops only the processes it creates. Leave those ports free. It retains logs and screenshots in the output directory and disposes of the temporary DB after the second Java process has read it back.

The demo models a bus-camera replay at the scenario time below. For recorded road media, enter the capture time with its UTC offset and the source identifier from the acquisition record. Local uploads require both values.

```sh
PY=worker/.venv/bin/python
IMAGE=$("$PY" -c 'from pathlib import Path; import ultralytics; print(Path(ultralytics.__file__).parent / "assets" / "bus.jpg")')
"$PY" scripts/ch13/live_demo.py --worker-python "$PWD/$PY" --input "$IMAGE" \
  --captured-at '2026-12-01T12:00:00Z' --source-id 'simulated:ultralytics-bus-replay' \
  --correction 'A blue and white bus and pedestrians are visible. A single photograph cannot establish their motion.' \
  --output "$RUN/live"
```

For a manual demonstration on the default ports, run `DRIVESCOPE_LLM_PROVIDER=ollama DRIVESCOPE_LLM_MODEL=gemma3:4b python3 scripts/run.py` from a fresh checkout. The default launcher runs a migration for an existing store and may start its own Ollama service on macOS if the port is free. Use an already running, verified model store. Sign in as the seeded driver (classroom password 12345), select DS-A1001 on Road Object Detection, choose the bus image, select YOLO + Vision LLM and start analysis. Wait for both a completed job and its unverified-content notice. Sign in separately as reviewer, open the Review Workbench, inspect the original photograph and model evidence, and save an independent correction. Restart Java against the same storage and H2 file. Reopen the same review and compare its original and correction. Keep the job ID, review ID and both Java process identities. The recorded demonstration used browser automation under these roles. Human stakeholder acceptance remains a separate decision.

## Verify the delivered files

From the repository root, verify every archived file against the manifest. Records distinguish the tested code commit, a development parent with a patch, and a configuration or historical observation. Exact process start/end times are available where the runner recorded them. File capture times are labeled where no process timestamp survived.

```sh
python3 - <<'PY'
from pathlib import Path
import hashlib, json
manifest = json.loads(Path("evidence/ch13/2026-12-05/evidence_manifest.json").read_text())
for item in manifest["artifacts"]:
    data = Path(item["path"]).read_bytes()
    assert len(data) == item["bytes"], item["path"]
    assert hashlib.sha256(data).hexdigest() == item["sha256"], item["path"]
print(len(manifest["artifacts"]), "artifact hashes verified")
PY
```

The Word supplement provides editable replacement paragraphs and tables for the supplied historical report. The evidence package and the executable code share the local submission branch. The companion Git bundle is incremental from public commit 0143042813483ed7f3c00f1e257f2e8b91df672d. To open it in an independent baseline clone, run `git bundle verify /path/to/Team10_Ch13_submission.bundle`, then `git fetch /path/to/Team10_Ch13_submission.bundle refs/heads/ch13/integration-evidence:refs/heads/ch13/integration-evidence` and `git switch ch13/integration-evidence`.

The December 6 verification used an offline Maven cache and npm ci in a fresh clone of 9ace641. Install websocket-client==1.8.0 in the interpreter launching live_demo.py. On an empty database the demo nominates the exact checkpoint as Researcher, approves as Reviewer and publishes as Admin. Use the 80e1e21 governance harness for the changed-checkpoint case.

## Final revision

Use d1da058 for the complete tested application and governance harness. Build the frontend with both npm test and npm run build. In the Analysis and Research views, model options are derived from published releases. Reproduce the IF08 and IF14 demonstration with scripts/ch13/governance_workflow.py. It creates a disposable database and starts real worker and backend processes. It supplies a changed checkpoint only inside its temporary directory. In production-like demonstrations supply the path to the same tested model store before launching Ollama.

The project-level XML was obtained with Manage Projects, the XML action on the project whose dashboard URL contains /814/, and Export as XML. A database-view export with an active search can omit most entities. The accepted export, its SHA-256 and the resolved endpoint count are in the dated model audit.

## Reproduce the local interface recheck

Check out f4d250e in a fresh directory and follow the dependency and local model installation steps above. Use a new evidence directory. Package the backend completely before launching any driver that uses its JAR. Generating contract fixtures after the last Maven clean keeps them available to both validators.

```sh
RUN=$(mktemp -d)
PY=worker/.venv/bin/python
mvn -f backend/pom.xml clean package
(cd frontend && npm ci && npm test && npm run build)
"$PY" -m pytest tests worker/tests --junitxml="$RUN/python.xml"
"$PY" scripts/ch13/generate_worker_contract.py
"$PY" scripts/ch13/check_openapi_contract.py
mvn -f backend/pom.xml -Dtest=RealWorkerContractIT test
"$PY" scripts/ch13/governance_workflow.py --source . --out "$RUN/governance" --interface-checks
"$PY" scripts/ch13/test_false_answer_workflow.py --out "$RUN/quarantine"
```

With local Ollama/Gemma started, run the browser demo described above. The governance command uses disposable file H2 and storage. It kills only its own test JVM, injects a filesystem error in that directory and verifies readback in replacement JVMs. The 30 sequential image test records one request/response series per fresh job. The test uses the native image dimensions and seed; the original hashed November protocol file was not identified in this repository. Config and provider probes are archived as runnable Python scripts in the dated interface recheck evidence directory.

## Local follow-up workloads

From the repository root, run the following after provisioning the dependencies and weights above. The integration fixture uses a fresh database and storage directory on each invocation. Supply a new output path.

```sh
(cd backend && mvn package)
worker/.venv/bin/python -m unittest discover -s worker/tests
worker/.venv/bin/python -m unittest discover -s tests -p test_functional_requirements.py
(cd frontend && npm test && npm run build)
worker/.venv/bin/python scripts/ch13/governance_workflow.py --source . --out /tmp/drivescope-local-followup-01 --interface-checks
```
