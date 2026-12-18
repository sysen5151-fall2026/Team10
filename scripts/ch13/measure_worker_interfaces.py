"""One local sample per boundary. Report timings and data sizes without a timing threshold."""
import hashlib
import json
import os
from pathlib import Path
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
os.environ["DRIVESCOPE_CLRNET_ONNX"] = "/nonexistent/unused-optional-weights"
os.environ["DRIVESCOPE_CLRNET_PTH"] = "/nonexistent/unused-optional-weights"
start = time.perf_counter()
from worker import server

ready_ms = (time.perf_counter() - start) * 1000
import ultralytics


def measure(rows, name, given, expected, operation, validate):
    begin = time.perf_counter()
    value = operation()
    duration = time.perf_counter() - begin
    row = dict(test_id=name, input=given, expected=expected, measured_ms=round(1000 * duration, 3),
               serialized_json_bytes=len(json.dumps(value, separators=(",", ":")).encode()),
               result="PASS" if validate(value) else "FAIL")
    rows.append(row)
    return value, row


def main():
    records = []
    image = Path(ultralytics.__file__).parent / "assets/bus.jpg"
    expected_hash = hashlib.sha256(image.read_bytes()).hexdigest()
    records.append(dict(test_id="W-PROBE-START", input="Fresh Python process; local weights; CPU warmup",
                        expected="Loaded model version matches bytes on disk", measured_ms=round(ready_ms, 3),
                        actual=server.VERSION, weight_bytes=server.WEIGHTS.stat().st_size,
                        result="PASS" if server.VERSION == "yolov8n-sha256:" + hashlib.sha256(server.WEIGHTS.read_bytes()).hexdigest() else "FAIL"))
    value, cell = measure(records, "W-PROBE-INFER", "Ultralytics bus.jpg", "One frame, bus detection and matching SHA-256",
                          lambda: server.analyze(image), lambda v: v["processedFrames"] == 1 and
                          v["inputSha256"] == expected_hash and v["detectionCounts"].get("bus", 0) >= 1)
    cell.update(input_sha256=expected_hash, input_bytes=image.stat().st_size, frames=value["processedFrames"],
                detections=value["detectionCounts"], model=value["modelVersion"])

    tracks = {}
    next_track = [1]
    for i, x in enumerate([100, 110, 120]):
        server.attach_tracks([{"label": "car", "bbox": [x-10, 90, x+10, 110]}], i, tracks, next_track)
    value, cell = measure(records, "W-PROBE-TRAJECTORY", "Constructed car centers x=100,110,120 px on frames 0,1,2",
                          "Six-frame projection lands at (180,100) px", lambda: server.trajectory_summary(tracks, False),
                          lambda v: v["status"] == "AVAILABLE" and v["predictions"][0]["projectedCenter"] == [180, 100])
    cell.update(status=value["status"], projected_center=value["predictions"][0]["projectedCenter"])

    with tempfile.TemporaryDirectory() as td:
        config = Path(td) / "llm.json"
        server.llm_adapter.CONFIG_FILE = config
        # Disable environment-dependent overrides to exercise only this isolated saved configuration.
        for key in tuple(os.environ):
            if key.startswith(("DRIVESCOPE_LLM_", "OPENAI_", "ARK_", "DASHSCOPE_")):
                os.environ.pop(key)
        value, cell = measure(records, "W-PROBE-CONFIG", "Save Ollama/Gemma disabled to isolated config file",
                              "Provider/model/enabled read back and disabled", lambda: server.llm_adapter.save_config(
                                  {"provider": "ollama", "model": "gemma3:4b", "enabled": False}), lambda v:
                              v["provider"] == "ollama" and v["model"] == "gemma3:4b" and v["enabled"] is False)
        cell.update(provider=value["provider"], model=value["model"], enabled=value["enabled"], config_bytes=config.stat().st_size)
    print(json.dumps(records, indent=2))
    return int(any(row["result"] != "PASS" for row in records))


if __name__ == "__main__":
    raise SystemExit(main())
