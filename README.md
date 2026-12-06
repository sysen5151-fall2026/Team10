# DriveScope Live

SYSEN 5151 — Team 10: Yuting Zhang, Yaqi Hu, Yirui Chen, Yunzhu Qiu, and Hanjie Li.

Chapter 13 submission contact: zhangyuting (Yuting Zhang). [Delivery verification record](evidence/ch13/delivery-verification/verification.txt)

DriveScope Live is a runnable road-scene analysis and evidence-management prototype. It connects Driver media analysis, enterprise vehicle/model administration, independent review, researcher comparison, approved notices, and auditable platform administration. It is advisory software only: it does not control a vehicle or establish collision probability, liability, or insurance decisions.

## Requirements-model baseline

The authoritative systems model is the Team 10 Innoslate project: [Cornell Innoslate project 814](https://cloud.innoslate.com/cornell/p/814/dashboard). Access may require a Cornell/Innoslate login.

Repository documentation preserves the model identifiers instead of inventing a separate architecture:

- **A.0–A.8 / I1–I8:** system boundary and external exchanges in [docs/context.md](docs/context.md).
- **N01–N21:** stakeholder needs and acceptance criteria in [SPEC.md](SPEC.md).
- **AD-00 and AD-01–AD-05:** role workflows in [docs/model-traceability.md](docs/model-traceability.md).
- **Native model export and diagrams:** the dated XML plus versioned PNG exports in [docs/innoslate-exports](docs/innoslate-exports).
- **Implementation crosswalk:** requirement/diagram → UI → API → code → evidence in [docs/implementation-traceability.md](docs/implementation-traceability.md).
- **Original report:** [Team 10 Business and Mission Analysis](docs/team10-business-mission-analysis.pdf).

The [final December 6 project snapshot](docs/innoslate-exports/innoslate-project-814-2026-12-06-final.xml) and the [Chapter 13 model decisions](docs/ch13/divergence_records.md) document the model used for delivery. The dated snapshots are retained for comparison.

## Implemented workflow

1. A Driver binds an enterprise vehicle, uploads an image/video or selects a local video for continuous sampling, and runs YOLO or YOLO + a configured vision LLM.
2. Every analysis retains media, vehicle/enterprise context, model key/version, status, structured output, and limitations.
3. The Driver can report an incorrect result or danger event without seeing internal reviewer corrections.
4. A Reviewer can inspect a case's original media and linked runs, open a case without Driver feedback, correct labels and directional risk, and record a decision.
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

Install Java 17, Maven, Node.js/npm and Python 3.10+. Media admission uses `ffprobe` to decode every submitted frame before accepting an upload. Install FFmpeg and make `ffprobe` and `ffmpeg` available on the PATH of the backend and its tests. You can also set `DRIVESCOPE_FFPROBE` to the executable path for the backend. The media matrix was exercised with FFmpeg 7.1.1. Ollama is optional.

```bash
git clone --branch ch13/verified-delivery-20261206 https://github.com/sysen5151-fall2026/Team10.git
cd Team10

cd frontend
npm ci
npm run build

cd ../backend
mvn -Dmaven.repo.local=.m2 test

cd ..
python3 -m venv worker/.venv
worker/.venv/bin/python -m pip install -r worker/requirements.txt
```

The repository includes `worker/models/yolov8n.pt`. It intentionally excludes database files, uploads, videos, API keys, logs, virtual environments, Maven caches, `node_modules`, and the nuScenes dataset.

Optional simulated six-camera data: place `v1.0-mini.tar` in the parent directory and run:

```bash
python scripts/prepare_dataset.py
```

Uploaded images and videos can use a published model without installing nuScenes. Realtime Analysis samples frames from a local video file selected in the browser.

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

## Media intake and account retirement

Local uploads require the original capture time with a UTC offset and a source identifier. The upload API returns a state and reason code. The Analysis, Research and Realtime screens collect those fields. Dataset selections use the source record. [Upload contract](road_media_sources/README.md)

Platform administrators can deactivate a user on **Admin → Users**. Deactivation invalidates all of that account’s sessions and preserves its evidence for an authorized custodian. The same page opens the installation retirement inventory. Review evidence dispositions and outstanding tasks, enter the decision and custodian, and complete retirement. The receipt is stored at `retirement-receipt.json` under the installation storage root. The user-facing API and authenticated worker endpoints close for that installation.

Start the matching worker at least once before retirement so it can inventory its configured provider credentials. For each provider credential listed under **External provider credentials**, record the issuer's revocation reference or the handover record that transfers responsibility to the named custodian. Use the record identifier supplied by the issuer or custodian. Entering a reference records the operator's decision. The provider handles changes to its own account. A local installation with an empty worker credential inventory requires no provider tickets.

## Media and model behavior

- Images and videos execute real YOLOv8n inference; results are not fixed mock detections.
- Long uploaded videos are uniformly sampled across the complete recording (up to 180 representative frames) and report `processedFrames`, `totalFrames`, `samplingMode`, coverage, latency, and cumulative sampled-frame counts.
- Realtime Analysis continuously plays a local video and sends the latest sampled frame to the synchronous `/api/realtime/frame` endpoint. YOLO boxes and confidence labels are overlaid on the playing video. Actual update frequency depends on CPU load and the configured sampling interval; this is not guaranteed native-video-frame-rate inference.
- `Sampled Lane Frames` retains selected timestamped images for background CLRNet lane detection and local vision-LLM interpretation. Each card shows separate processing states, predicted lane lines when available, and an English summary with expandable structured analysis. Model failures and insufficient lane evidence are shown explicitly.
- CLRNet uses the official CULane DLA34 checkpoint with CPU adaptations. Its preprocessing crops the upper image using the checkpoint configuration, resizes the remaining BGR image, and scales pixels to `[0, 1]`. Classical OpenCV lane estimates are labeled separately from CLRNet predictions.
- Vision-LLM interpretation is optional. Local Ollama can use `gemma3:4b`; cloud providers require their own API credentials. A ChatGPT subscription is not an API credential.
- LLM output is evidence-grounded guidance with explicit uncertainty. A single frame cannot establish intent, speed, future cut-in, or calibrated safety probability.

Configure LLM access as `admin` at <http://127.0.0.1:5173/admin/llm>. Secrets are stored only in `.local/llm.json` (ignored by Git), never returned to the browser, and never committed.

### CLRNet and local LLM setup

CLRNet source and its license are included under `worker/third_party/CLRNet`. Download the official CULane DLA34 checkpoint using the links in [the upstream README](worker/third_party/CLRNet/README.md), place it at `worker/models/clrnet/culane_dla34.pth`, and restart the worker. Before running lane analysis, nominate `clrnet-yolov8n` through the release API as Researcher, approve it as Reviewer and publish it as Admin. The release records the installed model's configuration and weights digest.

For local image interpretation, install Ollama and download a vision model:

```bash
ollama pull gemma3:4b
```

In the admin LLM settings, select Ollama, set `gemma3:4b`, and enable it. During a video demonstration, selected sampled frames run CLRNet followed by LLM interpretation in the background. LLM generation releases the CV worker lock so YOLO requests can continue. Language-model descriptions can contain errors and should be checked against the image.

### Five-minute product demo

1. Show this README and the repository, then log in as `driver` and select a bound demonstration vehicle.
2. Open Realtime Analysis, choose a local road video, and start analysis. Show the playing video with YOLO vehicle boxes and confidence scores.
3. Scroll to Sampled Lane Frames to inspect each frame's timestamp and the status of its lane and language-model analyses. A published, configured pipeline shows its output when it completes.
4. Open Simulated Scenes to inspect the selected frame's six camera views and reference annotations in the local nuScenes dataset. The optional precomputed preview and front-view detection apply to the scene's first frame. Reference Statistics aggregates the whole scene.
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
