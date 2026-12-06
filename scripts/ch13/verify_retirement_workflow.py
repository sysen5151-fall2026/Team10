"""Exercise media admission, administrative audit and installation retirement on private real services."""
import argparse
from contextlib import ExitStack
import hashlib
import io
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import sys
import tempfile
import time
from zipfile import ZipFile

import cv2
import numpy as np
import requests

from test_false_answer_workflow import now, port, ready, save, stop

ROOT = Path(__file__).resolve().parents[2]


def sha(data):
    return hashlib.sha256(data).hexdigest()


def run(output, source_jar):
    if output.exists():
        raise ValueError("Choose a new evidence file")
    if not shutil.which("ffprobe"):
        raise RuntimeError("Install FFmpeg and place ffprobe on the backend PATH")
    output.parent.mkdir(parents=True, exist_ok=True)
    evidence = {"startedUTC": now(), "http": []}
    with tempfile.TemporaryDirectory(prefix="drivescope-retirement-") as directory, ExitStack() as cleanup:
        state = Path(directory)
        storage = state / "storage"
        jar = Path(shutil.copy2(source_jar, state / "backend.jar"))
        evidence["jarSha256"] = sha(jar.read_bytes())
        evidence["workerSourceSha256"] = sha((ROOT / "worker/server.py").read_bytes())
        api_port, worker_port = port(), port()
        while api_port == worker_port:
            worker_port = port()
        worker_url = f"http://127.0.0.1:{worker_port}"
        api = f"http://127.0.0.1:{api_port}/api"
        key = secrets.token_urlsafe(32)
        env = dict(os.environ, DRIVESCOPE_STORAGE_ROOT=str(storage), DRIVESCOPE_WORKER_TOKEN=key,
                   DRIVESCOPE_WORKER_PORT=str(worker_port), DRIVESCOPE_WORKER_URL=worker_url,
                   SERVER_PORT=str(api_port), SPRING_SECURITY_USER_PASSWORD=secrets.token_urlsafe(32),
                   SPRING_DATASOURCE_URL="jdbc:h2:file:" + str(state / "db") + ";DB_CLOSE_ON_EXIT=FALSE")
        for provider in ("ARK", "OPENAI", "QWEN", "NVIDIA"):
            env.pop(provider + "_API_KEY", None)
        env["OPENAI_API_KEY"] = "synthetic-disabled-retirement-fixture"
        env["DRIVESCOPE_LLM_CONFIG_FILE"] = str(state / "isolated-llm.json")
        tokens, actors = {}, {}

        def start(name, command):
            log = cleanup.enter_context((state / (name + ".log")).open("w"))
            process = subprocess.Popen(command, cwd=state, env=env, stdout=log, stderr=subprocess.STDOUT)
            cleanup.callback(stop, process)
            return process

        def call(method, path, actor=None, status=200, **kwargs):
            headers = {"Authorization": "Bearer " + tokens[actor]} if actor else {}
            response = requests.request(method, api + path, headers=headers, timeout=30, **kwargs)
            request_id = response.headers.get("X-Request-ID")
            evidence["http"].append({"method": method, "path": path, "actor": actor, "status": response.status_code,
                                     "requestId": request_id})
            if response.status_code != status:
                raise AssertionError(f"{method} {path}: expected {status}, got {response.status_code}")
            return response

        def login(name, password="12345"):
            session = call("POST", "/auth/login", json={"username": name, "password": password}).json()
            tokens[name], actors[name] = session["token"], session["user"]["id"]

        def worker_access(method, path, expected):
            response = requests.request(method, worker_url + path, headers={"X-Worker-Token": key},
                                        json={} if method == "POST" else None, timeout=5)
            assert response.status_code == expected, (path, response.status_code)
            return response

        worker_command = [sys.executable, str(ROOT / "worker/server.py")]
        backend_command = ["java", "-jar", str(jar)]
        worker = start("worker", worker_command)
        ready(worker_url + "/health", worker)
        assert json.loads((storage / ".provider-credentials.json").read_text()) == ["openai:environment"]
        backend = start("backend", backend_command)
        ready(api + "/health", backend)
        for name in ("driver", "admin", "enterprise", "reviewer", "researcher"):
            login(name)

        password = secrets.token_urlsafe(18)
        disposable = call("POST", "/admin/users", "admin", json={"username": "retirement-fixture",
                          "displayName": "Retirement fixture", "password": password, "role": "DRIVER"}).json()
        login("retirement-fixture", password)
        assert call("GET", "/auth/me", "retirement-fixture").json()["id"] == disposable["id"]
        assert not call("PUT", "/admin/users/" + disposable["id"] + "/deactivate", "admin").json()["enabled"]
        call("GET", "/auth/me", "retirement-fixture", 403)
        call("POST", "/auth/login", status=401, json={"username": "retirement-fixture", "password": password})

        policy = {"retentionDays": 45, "autoPublishLowRisk": False, "analysisModelKey": "yolov8n"}
        denied = call("PUT", "/organization/policy", "reviewer", 403, json=policy)
        allowed = call("PUT", "/organization/policy", "enterprise", json=policy)
        audit = call("GET", "/organization/audit", "admin").json()
        evidence["policyAudit"] = []
        for response, actor, outcome in [(denied, "reviewer", "REJECTED"), (allowed, "enterprise", "SUCCESS")]:
            rows = [row for row in audit if row["requestId"] == response.headers["X-Request-ID"]]
            assert len(rows) == 1 and rows[0]["actorId"] == actors[actor] and rows[0]["outcome"] == outcome
            evidence["policyAudit"].append({k: rows[0][k] for k in ("requestId", "actorId", "action", "resourceId", "createdAt", "outcome")})

        vehicle = call("GET", "/vehicles", "driver").json()[0]["id"]
        pixels = np.zeros((64, 96, 3), np.uint8)
        pixels[16:48, 40:56, :] = 255
        encoded, png = cv2.imencode(".png", pixels)
        assert encoded
        data = png.tobytes()
        files = {"file": ("scenario.png", data, "image/png")}
        metadata = {"vehicleId": vehicle, "sourceId": "simulated:retirement-workflow"}
        bad = call("POST", "/assets/upload", "driver", 400, files=files, data=metadata).json()
        metadata["capturedAt"] = "2026-01-01T00:00:00Z"
        asset = call("POST", "/assets/upload", "driver", files=files, data=metadata).json()
        assert asset["state"] == "ACCEPTED" and asset["sourceId"] == metadata["sourceId"]
        assert bad["state"] == "REJECTED" and len(call("GET", "/assets", "driver").json()) == 1
        evidence["input"] = {"assetId": asset["id"], "sha256": sha(data), "capturedAt": asset["capturedAt"],
                             "sourceId": asset["sourceId"], "missingTimeCode": bad["code"]}

        version = worker_access("GET", "/runtime/yolov8n", 200).json()["detector"]
        release = call("POST", "/releases", "researcher", json={"pipeline": "yolov8n", "modelVersion": version}).json()["id"]
        release_path = "/releases/" + release
        call("POST", release_path + "/evaluation", "researcher", json={"evidencePath": Path(__file__).name,
             "sha256": sha(Path(__file__).read_bytes()), "conclusion": "Controlled local retirement regression"})
        call("POST", release_path + "/approve", "reviewer")
        assert call("POST", release_path + "/publish", "admin").json()["status"] == "PUBLISHED"
        pending = call("POST", "/releases", "researcher",
                       json={"pipeline": "ms2-yolov8n", "modelVersion": version}).json()["id"]
        job = call("POST", "/jobs", "driver", json={"assetId": asset["id"], "modelKey": "yolov8n"}).json()
        deadline = time.monotonic() + 60
        while job["status"] in ("QUEUED", "PROCESSING") and time.monotonic() < deadline:
            time.sleep(.2)
            job = call("GET", "/jobs/" + job["id"], "reviewer").json()
        assert job["status"] == "COMPLETED", job["status"]
        result = json.loads(job["resultJson"])
        assert result["inputSha256"] == sha(data) and result["modelVersion"] == version

        decision = {"reason": "End of isolated pilot", "custodian": "Classroom evidence custodian", "transferTaskIds": [pending],
                    "providerDecisions": {"openai:environment": {"action": "TRANSFERRED", "reference": "PILOT-51"}}}
        call("POST", "/admin/retirement/complete", "reviewer", 403, json=decision)
        call("POST", "/admin/retirement/complete", "admin", 400, json=decision)
        route = "/assets/" + asset["id"] + "/disposition/"
        call("POST", route + "ARCHIVE", "admin", json={"reason": "Custodian retention"})
        exported = call("POST", route + "EXPORT", "admin", json={"reason": "Verify the handover package"})
        with ZipFile(io.BytesIO(exported.content)) as package:
            assert package.read("original") == data
            assert json.loads(package.read("jobs/" + job["id"] + ".json"))["inputSha256"] == sha(data)
        evidence["operatingJob"] = {"jobId": job["id"], "releaseId": release, "pipeline": result["mode"],
                                    "modelVersion": version, "exportSha256": sha(exported.content)}
        inventory = call("GET", "/admin/retirement", "admin").json()
        assert not inventory["blockers"] and inventory["evidence"][0]["originalSha256"] == sha(data)
        assert inventory["providerCredentials"] == ["openai:environment"]
        call("POST", "/admin/retirement/complete", "admin", 400, json=dict(decision, transferTaskIds=[]))
        call("POST", "/admin/retirement/complete", "admin", 400, json=dict(decision, providerDecisions={}))
        receipt = call("POST", "/admin/retirement/complete", "admin", json=decision).json()
        assert receipt == json.loads((storage / "retirement-receipt.json").read_text())
        assert receipt["inventory"] == inventory and receipt["authorizedBy"] == actors["admin"]
        assert receipt["state"] == "COMPLETE" and receipt["remainingEnabledAccounts"] == receipt["remainingSessions"] == 0
        assert receipt["providerDecisions"] == decision["providerDecisions"]
        assert receipt["newlyDisabledAccounts"] == len(inventory["accounts"]) - 1
        assert receipt["revokedSessions"] == inventory["sessions"] == len(tokens) - 1
        assert set(receipt["transferredTaskIds"]) == {pending} and set(receipt["closedTaskIds"]) == {release}
        assert (storage / ".retired").is_file()
        evidence["receipt"] = receipt

        def assert_closed(stage):
            call("GET", "/auth/me", "admin", 410)
            call("GET", "/jobs/" + job["id"], "driver", 410)
            call("POST", "/auth/login", status=410, json={"username": "admin", "password": "12345"})
            for method, route in [("GET", "/runtime/yolov8n"), ("GET", "/llm/status"),
                                  ("POST", "/llm/config"), ("POST", "/infer")]:
                worker_access(method, route, 403)
            assert requests.get(worker_url + "/health", timeout=4).json()["status"] == "RETIRED"
            assert json.loads((storage / "retirement-receipt.json").read_text()) == receipt
            evidence[stage] = {"oldAdminSession": 410, "oldDriverSession": 410, "newLogin": 410,
                               "oldWorkerKey": {p: 403 for p in ["/runtime/yolov8n", "/llm/status", "/llm/config", "/infer"]},
                               "persistedReceiptMatches": True}

        assert_closed("immediateAccess")
        stop(backend)
        stop(worker)
        worker = start("worker-restart", worker_command)
        ready(worker_url + "/health", worker)
        backend = start("backend-restart", backend_command)
        deadline = time.monotonic() + 75
        while time.monotonic() < deadline and backend.poll() is None:
            try:
                if requests.get(api + "/health", timeout=2).status_code == 410:
                    break
            except requests.ConnectionError:
                pass
            time.sleep(.2)
        assert_closed("accessAfterProcessRestarts")
    evidence.update(status="PASS", finishedUTC=now())
    save(output, evidence)
    print(f"PASS — {len(evidence['http'])} API responses, 1 YOLO job, 1 archived and exported input, "
          f"{receipt['newlyDisabledAccounts']} accounts disabled, {receipt['revokedSessions']} sessions revoked, "
          "4 protected worker routes denied before and after restart.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", type=Path, required=True, help="New JSON evidence file")
    parser.add_argument("--jar", type=Path, default=ROOT / "backend/target/drivescope-backend-0.1.0.jar")
    args = parser.parse_args()
    run(args.out.resolve(), args.jar.resolve())
