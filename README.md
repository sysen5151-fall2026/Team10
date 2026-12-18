# DriveScope Live

SYSEN 5151 — Team 10: Yuting Zhang, Yaqi Hu, Yirui Chen, Yunzhu Qiu, and Hanjie Li.

DriveScope Live is a runnable road-scene analysis and evidence-management prototype. It connects Driver media analysis, enterprise vehicle/model administration, independent review, researcher comparison, approved notices, and auditable platform administration. It is advisory software only: it does not control a vehicle or establish collision probability, liability, or insurance decisions.

## Final report and demonstration

Start in the root of this checkout. The [build and demonstration guide](DEMONSTRATION.md) runs the Driver–Reviewer workflow from this source tree. The report preserves the exact historical demonstration revision [505e00d](https://github.com/sysen5151-fall2026/Team10/commit/505e00d8c7266453e4ddd67925f5c4868b57641c). This delivery also includes the [workload rerun](docs/ch13/workload_rerun_results_2026-12-06.md) and the [MOP.1 timing evidence](verification/mop1/README.md).

| Report evidence | Where to check it |
| --- | --- |
| SRD-1.5.1 session expiry and disabled accounts | [PR #13](https://github.com/sysen5151-fall2026/Team10/pull/13) |
| SRD-1.5.5 administrative decisions | [AdministrativeAuditTests](backend/src/test/java/com/drivescope/AdministrativeAuditTests.java) |
| SRD-1.6.7 session revocation | [UserLifecycleTests](backend/src/test/java/com/drivescope/UserLifecycleTests.java) |
| SYS-FR-003 and SYS-FR-004 timing window | [Table 19 source files](verification/mop1/) and [checker](scripts/check_mop1.py) |

To reproduce the simulation rows of Table 19 with Python 3.10 or newer, without starting the application, run the following commands.

```sh
python3 scripts/check_mop1.py
python3 scripts/test_mop1.py
```

For a separate check against the original Innoslate files, extract the report's DriveScope_Simulation_Evidence.zip and pass its directory to `python3 scripts/test_mop1.py /path/to/exports`. The measured browser trials and the simulated trials have separate rows in Table 19.

## Requirements-model baseline

The authoritative systems model is the Team 10 Innoslate project: [Cornell Innoslate project 814](https://cloud.innoslate.com/cornell/p/814/dashboard). Access may require a Cornell/Innoslate login.

Repository documentation preserves the model identifiers instead of inventing a separate architecture:

- **A.0–A.8 / I1–I8:** system boundary and external exchanges in [docs/context.md](docs/context.md).
- **N01–N21:** stakeholder needs and acceptance criteria in [SPEC.md](SPEC.md).
- **AD-00 and AD-01–AD-05:** role workflows in [docs/model-traceability.md](docs/model-traceability.md).
- **Native model export and diagrams:** the dated XML plus versioned PNG exports in [docs/innoslate-exports](docs/innoslate-exports).
- **Implementation crosswalk:** requirement/diagram → UI → API → code → evidence in [docs/implementation-traceability.md](docs/implementation-traceability.md).
- **Original report:** [Team 10 Business and Mission Analysis](docs/team10-business-mission-analysis.pdf).

The historical native export used by the earlier architecture crosswalk is [the November 22 project snapshot](docs/innoslate-exports/innoslate-project-814-2026-11-22.xml), with 1,413 entities and 9,568 relationships. The [Chapter 13 model decisions](docs/ch13/divergence_records.md) identify missing later integration actions and distinguish direct model relations from implementation allocations. Recheck the submitted crosswalk with `python3 scripts/ch13/audit_model.py`.

## Implemented workflow

1. A Driver binds an enterprise vehicle, uploads an image/video or selects a local video for continuous sampling, and runs YOLO or YOLO + a configured vision LLM.
2. Every analysis retains media, vehicle/enterprise context, model key/version, status, structured output, and limitations.
3. The Driver can report an incorrect result or danger event without seeing internal reviewer corrections.
4. A Reviewer can independently inspect the complete scene, open a case without Driver feedback, correct labels/directional risk, and record a decision.
5. A Researcher can run registered pipelines against the same evidence and compare outputs.
6. An Enterprise Admin manages vehicle-model catalogs, physical vehicles, VIN/plate records, bindings, organization model policy, members, review notices, and publication.
7. A Platform Admin manages users and global configuration and can inspect system-wide records.

The seeded fleet uses recognizable model names—Tesla Model 3, Toyota RAV4, and BYD Seal—but all seeded VINs, plates, users, and ownership records are fictional demonstration data. No manufacturer relationship is implied.

## Technology and repository layout

```text
frontend/       Vue 3 + TypeScript + Vite role-based web UI
backend/        Java 17 + Spring Boot + Spring Security + JPA/H2 API
worker/         Python + OpenCV + Ultralytics YOLO + optional vision LLM adapter
scripts/        setup, migration, start/stop, smoke and browser checks
verification/   verification summaries and representative UI captures
docs/           context, requirements/model traceability, ADRs and diagram exports
```

Runtime chain:

```text
Browser → Spring Boot API → authenticated storage / H2
                         → Python inference worker → YOLOv8n
                                                   → optional Ollama/OpenAI/Qwen-compatible vision LLM
```

## Prerequisites and first-time setup

See [DEMONSTRATION.md](DEMONSTRATION.md) for the tested Apple Silicon setup, the pinned Python environment, the model service and the browser workflow. The earlier [Chapter 13 guide](docs/ch13/clean_build_and_demo.md) records the source used for that chapter only.

## Start, stop, and URLs

```bash
python scripts/run.py
python scripts/run.py restart
python scripts/run.py stop
```

- Web UI: <http://127.0.0.1:5173>
- API health: <http://127.0.0.1:8080/api/health>
- Inference worker health: <http://127.0.0.1:8090/health>
- Runtime logs: `.runtime/backend.log`, `.runtime/frontend.log`, `.runtime/worker.log`

Local demo password for every seeded account is `12345`:

| Username | Role | Main responsibility |
| --- | --- | --- |
| `admin` | ADMIN | global users, configuration, records |
| `enterprise` | ENTERPRISE_ADMIN | organization, models, fleet, approvals |
| `driver` | DRIVER | vehicle-bound analysis, feedback, notices |
| `reviewer` | REVIEWER | independent scene review and correction |
| `researcher` | RESEARCHER | reproducible pipeline comparison |

These credentials are local demonstrations only and must not be used for deployment.

## Media and model behavior

- Images and videos execute real YOLOv8n inference; results are not fixed mock detections.
- Long uploaded videos are uniformly sampled across the complete recording (up to 180 representative frames) and report `processedFrames`, `totalFrames`, `samplingMode`, coverage, latency, and cumulative sampled-frame counts.
- Realtime Analysis continuously plays a local video and sends the latest sampled frame to the synchronous `/api/realtime/frame` endpoint. YOLO boxes and confidence labels are overlaid on the playing video. Actual update frequency depends on CPU load and the configured sampling interval; this is not guaranteed native-video-frame-rate inference.
- `Sampled Lane Frames` shows separate CLRNet and local LLM statuses for each timestamp. Unavailable lane inference leaves the published LLM pipeline usable. Driver views keep unverified language-model content in the review queue.
- CLRNet uses the official CULane DLA34 checkpoint with CPU adaptations. Its preprocessing crops the upper image using the checkpoint configuration, resizes the remaining BGR image, and scales pixels to `[0, 1]`. Classical OpenCV lane estimates are labeled separately from CLRNet predictions.
- Vision-LLM interpretation is optional. Local Ollama can use `gemma3:4b`; cloud providers require their own API credentials. A ChatGPT subscription is not an API credential.
- LLM output is evidence-grounded guidance with explicit uncertainty. A single frame cannot establish intent, speed, future cut-in, or calibrated safety probability.

Configure LLM access as `admin` at <http://127.0.0.1:5173/admin/llm>. Secrets are stored only in `.local/llm.json` (ignored by Git), never returned to the browser, and never committed.

### CLRNet and local LLM setup

The optional CLRNet adapter uses the source under `worker/third_party/CLRNet`. The checkpoint stays outside Git. To reproduce the CULane DLA34 setup, start with the environment in [DEMONSTRATION.md](DEMONSTRATION.md), then install the additional runtime dependencies. The following commands download the [official release](https://github.com/Turoad/CLRNet/releases/tag/models) to a temporary directory and verify its extracted weights before installation.

```bash
(
  set -e
  PY="$PWD/worker/.venv/bin/python"
  "$PY" -m pip install 'setuptools<81' wheel
  "$PY" -m pip install --no-build-isolation mmcv==1.7.2 addict==2.4.0 yapf==0.43.0
  STAGE="$(mktemp -d)"
  curl -fL https://github.com/Turoad/CLRNet/releases/download/models/culane_dla34.pth.zip -o "$STAGE/weights.zip"
  unzip -p "$STAGE/weights.zip" culane_dla34.pth > "$STAGE/culane_dla34.pth"
  (cd "$STAGE" && echo '3750c1b1a93a4c77c1e159c0f76d60a1b17c7960f1a60f8dd6b4c8ea11917c7c  culane_dla34.pth' | shasum -a 256 -c -)
  mkdir -p worker/models/clrnet
  cp -i "$STAGE/culane_dla34.pth" worker/models/clrnet/
)
```

Restart the worker after installing weights. An ONNX model at `worker/models/clrnet.onnx` or `DRIVESCOPE_CLRNET_ONNX` takes precedence. The worker records the active checkpoint SHA-256 and adapter version at load time. A missing or incompatible model blocks CLRNet nomination. Changing the worker code or loaded model requires a new matching release.

After building the backend JAR, run the optional three-frame test against a temporary database. It checks nomination, approval, publication and inference with the installed checkpoint. The synthetic clip tests the integration and may contain insufficient lane evidence.

```bash
worker/.venv/bin/python scripts/ch13/clip_probe.py --source . --out "$(mktemp -d)" --pipeline clrnet-yolov8n
```

In the running application, the Researcher nominates each pipeline with the YOLO version from the worker's `/health` response. A Reviewer approves it and an Admin publishes it. Use `yolov8n` for the live overlay, `clrnet-yolov8n` for learned lane detection and `yolo-llm` for independent interpretation.

For local image interpretation, install Ollama and download a vision model:

```bash
ollama pull gemma3:4b
```

In the admin LLM settings, select Ollama, set `gemma3:4b`, and enable it. During a video demonstration, selected sampled frames run CLRNet followed by LLM interpretation in the background. LLM generation releases the CV worker lock so YOLO requests can continue. Language-model descriptions can contain errors and should be checked against the image.

### Five-minute product demo

1. Show this README and the repository, then log in as `driver` and select a bound demonstration vehicle.
2. Open Realtime Analysis, choose a local road video, and start analysis. Show the playing video with YOLO vehicle boxes and confidence scores.
3. Scroll to Sampled Lane Frames. Show timestamps, available lane predictions and the separate local LLM review status.
4. Open Simulated Scenes to inspect synchronized six-camera nuScenes imagery when the optional local dataset and prepared artifacts are installed. Prepared artifacts are generated locally and are not included in Git.
5. Briefly show researcher comparison and the feedback/review workflow. Identify working features and remaining limits, including CPU latency and uncertain lane or language-model predictions.

## Verification

```bash
cd backend
mvn -o -Dmaven.repo.local=.m2 test

cd ../frontend
npm run build

cd ..
worker/.venv/bin/python -m unittest discover -s worker/tests -v

# services must be running
python scripts/smoke_test.py
```

The automated suites cover authentication and role isolation, cross-organization denial, vehicle binding, review and notice workflow, versioned approval, media expiry, model-service failure handling, LLM response validation, actual image/video inference, and corrupt-media rejection.

## Security and data handling

- BCrypt passwords and server-side opaque sessions.
- Role, organization, vehicle ownership, assignment, and resource-scope authorization.
- Authenticated media access with storage path containment.
- One-time hashed binding codes and binding history.
- Organization retention settings and 24-hour temporary realtime frames.
- Audit events for sensitive workflow and configuration changes.
- Original model output remains separate from human review corrections.

This remains a course prototype, not a production compliance certification. Automatic face/license-plate anonymization, high availability, a durable external queue, production SSO, calibrated risk prediction, BEV fusion, and vehicle actuation are not implemented.

## Contribution and model synchronization

1. Pull `main` and create a feature branch.
2. If behavior changes, update implementation and tests.
3. If requirements/model content changes, update Innoslate first (or document the approved source), export XML/diagrams, and update [docs/implementation-traceability.md](docs/implementation-traceability.md).
4. Run all three verification commands above.
5. Never commit `.local/`, `.runtime/`, `backend/data/`, videos, credentials, or personal data.
