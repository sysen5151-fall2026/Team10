import csv
import hashlib
import importlib.util
import json
import sys
import tempfile
import threading
import unittest
import urllib.request
from pathlib import Path
from unittest.mock import patch

import numpy as np

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
spec = importlib.util.spec_from_file_location("guardrail_worker", ROOT / "server.py")
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)

sys.path.insert(0, str(ROOT))
import llm_adapter as llm


def detection(label="car", center=(100.0, 100.0), size=20.0):
    x, y = center
    return {"label": label, "bbox": [x - size, y - size, x + size, y + size]}


class TrackingEvidenceTests(unittest.TestCase):
    def tracks(self, centers):
        tracks = {}
        next_track = [1]
        for frame, center in enumerate(centers):
            items = [detection(center=center)]
            worker.attach_tracks(items, frame, tracks, next_track)
        return tracks

    def test_single_frame_is_conservative(self):
        tracks = self.tracks([(100, 100)])
        tracking = worker.track_summary(tracks, False)
        trajectory = worker.trajectory_summary(tracks, False)
        self.assertEqual(tracking["status"], "INSUFFICIENT_EVIDENCE")
        self.assertEqual(trajectory["status"], "INSUFFICIENT_EVIDENCE")
        self.assertEqual(trajectory["predictions"], [])
        self.assertIn("at least three", trajectory["reason"].lower())
        self.assertNotIn("collision probability", trajectory["reason"].lower())

    def test_two_observations_make_tracking_available_but_not_trajectory(self):
        tracks = self.tracks([(100, 100), (110, 100)])
        tracking = worker.track_summary(tracks, False)
        trajectory = worker.trajectory_summary(tracks, False)
        self.assertEqual(tracking["status"], "AVAILABLE")
        self.assertEqual(tracking["tracks"][0]["observations"], 2)
        self.assertEqual(trajectory["status"], "INSUFFICIENT_EVIDENCE")

    def test_three_observations_make_trajectory_available(self):
        tracks = self.tracks([(100, 100), (110, 100), (120, 100)])
        trajectory = worker.trajectory_summary(tracks, False)
        self.assertEqual(trajectory["status"], "AVAILABLE")
        prediction = trajectory["predictions"][0]
        self.assertEqual(prediction["basisObservations"], 3)
        self.assertEqual(prediction["projectedCenter"], [180.0, 100.0])
        self.assertEqual(prediction["method"], "constant-image-velocity-v1")

    def test_stable_id_and_disappearing_object(self):
        tracks = {}
        next_track = [1]
        first = [detection(center=(100, 100))]
        worker.attach_tracks(first, 0, tracks, next_track)
        worker.attach_tracks([], 1, tracks, next_track)
        third = [detection(center=(104, 100))]
        worker.attach_tracks(third, 2, tracks, next_track)
        self.assertEqual(first[0]["trackId"], third[0]["trackId"])
        self.assertEqual(len(tracks), 1)

    def test_two_same_class_objects_keep_distinct_ids(self):
        tracks = {}
        next_track = [1]
        first = [detection(center=(100, 100)), detection(center=(300, 100))]
        worker.attach_tracks(first, 0, tracks, next_track)
        second = [detection(center=(110, 100)), detection(center=(290, 100))]
        worker.attach_tracks(second, 1, tracks, next_track)
        self.assertEqual({x["trackId"] for x in first}, {1, 2})
        self.assertEqual({x["trackId"] for x in second}, {1, 2})


class LaneGuardrailTests(unittest.TestCase):
    def test_blank_frame_is_insufficient(self):
        image = np.zeros((360, 640, 3), dtype=np.uint8)
        result = worker.road_geometry(image)
        self.assertEqual(result["status"], "INSUFFICIENT_EVIDENCE")
        self.assertIn("classical-lane-boundary-estimate-v1", result["method"])
        self.assertIn("not visible", result["reason"].lower())

    def test_clrnet_unavailable_is_explicit_fallback(self):
        image = np.zeros((360, 640, 3), dtype=np.uint8)
        with patch.object(worker, "CLRNET_NET", None):
            result = worker.clrnet_geometry(image)
        self.assertEqual(result["status"], "UNAVAILABLE")
        self.assertEqual(result["method"], "clrnet-unavailable-classical-fallback-v1")
        self.assertIn("classical lane-boundary fallback", result["warning"])
        self.assertNotEqual(result["method"], "clrnet-onnx-v1")

    def test_invalid_onnx_shape_fails_closed(self):
        class BadNet:
            def setInput(self, blob):
                pass
            def forward(self):
                return np.zeros((4, 2), dtype=np.float32)
        image = np.zeros((360, 640, 3), dtype=np.uint8)
        with patch.object(worker, "CLRNET_NET", BadNet()), patch.object(worker, "CLRNET_HEAD", None):
            with self.assertRaises(ValueError):
                worker.clrnet_geometry(image)

    def test_onnx_fewer_than_two_lanes_is_insufficient(self):
        class OneLaneNet:
            def setInput(self, blob):
                pass
            def forward(self):
                return np.array([[[0.2, 0.2], [0.2, 0.4], [0.2, 0.6]], [[0.0, -1.0], [0.0, -1.0], [0.0, -1.0]]], dtype=np.float32)
        image = np.zeros((360, 640, 3), dtype=np.uint8)
        with patch.object(worker, "CLRNET_NET", OneLaneNet()), patch.object(worker, "CLRNET_HEAD", None):
            result = worker.clrnet_geometry(image)
        self.assertEqual(result["status"], "INSUFFICIENT_EVIDENCE")
        self.assertEqual(result["method"], "clrnet-onnx-v1")


class ProviderAndArtifactTests(unittest.TestCase):
    def request_worker(self, body, token=None, endpoint="/infer"):
        from http.server import ThreadingHTTPServer
        server = ThreadingHTTPServer(("127.0.0.1", 0), worker.Handler)
        thread = threading.Thread(target=server.handle_request)
        thread.start()
        request = urllib.request.Request(
            f"http://127.0.0.1:{server.server_address[1]}{endpoint}",
            data=json.dumps(body).encode() if body is not None else None,
            headers={"Content-Type": "application/json", **({"X-Worker-Token": token} if token else {})},
        )
        try:
            with urllib.request.urlopen(request) as response:
                return response.status, json.loads(response.read())
        except urllib.error.HTTPError as error:
            return error.code, json.loads(error.read())
        finally:
            thread.join(timeout=2)
            server.server_close()

    def test_clrnet_missing_or_unloadable_weights_cannot_be_nominated(self):
        with tempfile.TemporaryDirectory() as tmp, patch.multiple(
                worker, CLRNET_ONNX=Path(tmp)/"lanes.onnx", CLRNET_PTH=Path(tmp)/"missing.pth"):
            self.assertEqual(worker.load_clrnet(), (None, None, None))
            worker.CLRNET_ONNX.write_bytes(b"invalid network")
            with self.assertLogs(level="WARNING"):
                self.assertEqual(worker.load_clrnet(), (None, None, None))
            with patch.multiple(worker, CLRNET_NET=None, CLRNET_HEAD=None, CLRNET_RUNTIME=None):
                status, error = self.request_worker(None, worker.WORKER_TOKEN, "/runtime/clrnet-yolov8n")
                self.assertEqual(status, 422)
                self.assertIn("CLRNet unavailable", error["error"])
                self.assertNotIn("clrnet", worker.runtime_config("yolov8n"))

    def test_clrnet_release_matches_loaded_checkpoint_and_adapter_before_using_cache(self):
        import cv2
        with tempfile.TemporaryDirectory() as tmp, patch.multiple(
                worker, STORAGE=Path(tmp).resolve(), CLRNET_ONNX=Path(tmp)/"lanes.onnx"):
            worker.CLRNET_ONNX.write_bytes(b"first checkpoint")
            with patch.object(cv2.dnn, "readNetFromONNX") as loader:
                loader.return_value.empty.return_value = False
                loader.return_value.forward.return_value = np.zeros((2, 3, 2), dtype=np.float32)
                net, head, identity = worker.load_clrnet()
                self.assertEqual(loader.call_args.args[0].tobytes(), b"first checkpoint")
            # A replacement on disk must never relabel the network already resident in memory.
            worker.CLRNET_ONNX.write_bytes(b"replacement")
            with patch.multiple(worker, CLRNET_NET=net, CLRNET_HEAD=head, CLRNET_RUNTIME=identity):
                status, release = self.request_worker(None, worker.WORKER_TOKEN, "/runtime/clrnet-yolov8n")
                self.assertEqual(status, 200)
                self.assertEqual(release["detector"], worker.VERSION)
                self.assertEqual(release["clrnet"]["adapter"], "clrnet-onnx-v1")
                self.assertEqual(release["clrnet"]["checkpointSha256"], hashlib.sha256(b"first checkpoint").hexdigest())
                image = Path(tmp)/"frame.png"
                cv2.imwrite(str(image), np.zeros((80, 100, 3), np.uint8))
                body = dict(path=str(image), jobId="clrnet", requestId="trace", modelKey="clrnet-yolov8n",
                            expectedModelVersion=worker.VERSION, releaseConfiguration=release)
                status, result = self.request_worker(body, worker.WORKER_TOKEN)
                self.assertEqual(status, 200)
                self.assertEqual(result["roadGeometry"]["method"], release["clrnet"]["adapter"])
                for field in ("checkpointSha256", "adapter"):
                    with patch.dict(identity, {field: "changed"}):
                        status, error = self.request_worker(body, worker.WORKER_TOKEN)
                        self.assertEqual(status, 422)
                        self.assertIn("differs from published", error["error"])

    def test_worker_rejects_missing_and_wrong_tokens(self):
        body = {"path": str(ROOT / "models" / "missing.jpg")}
        status, payload = self.request_worker(body)
        self.assertEqual(status, 403)
        self.assertIn("authentication", payload["error"].lower())
        status, payload = self.request_worker(body, "wrong-token")
        self.assertEqual(status, 403)
        self.assertIn("authentication", payload["error"].lower())

    def test_worker_rejects_paths_outside_storage_before_processing(self):
        body = {"path": "/tmp/outside-drivescope.jpg"}
        with patch.object(worker, "analyze", side_effect=AssertionError("inference must not run")):
            status, payload = self.request_worker(body, worker.WORKER_TOKEN)
        self.assertEqual(status, 422)
        self.assertIn("outside storage", payload["error"].lower())

    def test_worker_rejects_symlink_escape(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "storage"; outside = Path(tmp) / "outside"
            root.mkdir(); outside.mkdir(); (outside / "scene.jpg").write_bytes(b"not an image")
            (root / "linked").symlink_to(outside, target_is_directory=True)
            with patch.object(worker, "STORAGE", root):
                status, payload = self.request_worker({"path": str(root / "linked" / "scene.jpg")}, worker.WORKER_TOKEN)
            self.assertEqual(status, 422)
            self.assertIn("outside storage", payload["error"].lower())

    def test_worker_rejects_url_encoded_traversal_path(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp) / "storage"; root.mkdir()
            with patch.object(worker, "STORAGE", root):
                status, payload = self.request_worker({"path": str(root / "%2e%2e" / "outside.jpg")}, worker.WORKER_TOKEN)
            self.assertEqual(status, 422)
            self.assertIn("missing", payload["error"].lower())

    def test_concurrent_first_start_publishes_one_complete_worker_token(self):
        from concurrent.futures import ThreadPoolExecutor
        with tempfile.TemporaryDirectory() as tmp:
            token_file = Path(tmp) / ".local" / "worker.token"
            ready = threading.Barrier(12)
            def start_worker(_):
                ready.wait(timeout=10)
                return worker.read_or_create_worker_token(token_file)
            with ThreadPoolExecutor(max_workers=12) as pool:
                tokens = list(pool.map(start_worker, range(12)))
            self.assertEqual(len(set(tokens)), 1)
            self.assertGreaterEqual(len(tokens[0]), 40)
            self.assertEqual(token_file.read_text(), tokens[0])
            self.assertEqual(token_file.stat().st_mode & 0o777, 0o600)
            self.assertEqual(list(token_file.parent.iterdir()), [token_file])

    def test_infer_request_fields_and_cache_pipeline_identity(self):
        import cv2
        with tempfile.TemporaryDirectory() as tmp:
            image = Path(tmp) / "black.png"
            cv2.imwrite(str(image), np.zeros((80, 100, 3), np.uint8))
            body = {"path": str(image), "jobId": "same-job", "requestId": "trace"}
            with patch.object(worker, "STORAGE", Path(tmp).resolve()):
                for key, expected in [("yolov8n", "yolo-inference"), ("ms2-yolov8n", "ms2-parallel-yolo-inference")]:
                    status, result = self.request_worker(dict(body, modelKey=key), worker.WORKER_TOKEN)
                    self.assertEqual(status, 200)
                    self.assertEqual(result["mode"], expected)
                for invalid in [dict(body, modelKey="other"), dict(body, jobId=42),
                                dict(body, requestId=None), dict(body, path=False), []]:
                    status, _ = self.request_worker(invalid, worker.WORKER_TOKEN)
                    self.assertEqual(status, 422)
                for missing in ["path", "jobId", "requestId"]:
                    invalid = dict(body)
                    del invalid[missing]
                    status, _ = self.request_worker(invalid, worker.WORKER_TOKEN)
                    self.assertEqual(status, 422)

    def test_corrupt_video_is_rejected_before_inference(self):
        with tempfile.TemporaryDirectory() as tmp:
            corrupt = Path(tmp) / "corrupt.mp4"; corrupt.write_bytes(b"not a video")
            with self.assertRaises(ValueError):
                worker.analyze(corrupt)

    def test_timeout_returns_failed_without_provider_body(self):
        with tempfile.TemporaryDirectory() as tmp:
            config = patch.object(llm, "CONFIG_FILE", Path(tmp) / "llm.json")
            config.start()
            try:
                llm.save_config({"provider": "ark", "model": "test", "apiKey": "secret-key", "enabled": True})
                image = Path(tmp) / "image.jpg"
                import cv2
                cv2.imwrite(str(image), np.zeros((32, 32, 3), dtype=np.uint8))
                with patch.object(llm.urllib.request, "urlopen", side_effect=TimeoutError("simulated timeout")):
                    result = llm.analyze_scene(image, {})
                self.assertEqual(result["status"], "FAILED")
                self.assertNotIn("secret-key", json.dumps(result))
                self.assertNotIn("simulated timeout", json.dumps(result))
            finally:
                config.stop()

    def test_malformed_and_oversized_responses_fail_closed(self):
        invalid = [
            "[]",
            '{"summary":"x"}',
            '{"summary":"x","observations":{},"concerns":[],"limitations":[]}',
            json.dumps({"summary": "x", "observations": ["x"] * 6, "concerns": ["x"], "limitations": ["x"], "directions": {"left": ["x", "y"], "front": ["x", "y"], "right": ["x", "y"], "rear": ["x", "y"]}, "cutInConcerns": ["x"], "riskAssessment": {"overallLevel": "INVALID", "overallReason": "x", "directions": {}}}),
            "x" * 24001,
        ]
        for value in invalid:
            with self.subTest(value=value[:30]):
                with self.assertRaises(ValueError):
                    llm.validate_output(value)

    def test_campaign_summary_is_internally_consistent(self):
        import cv2
        sys.path.insert(0, str(ROOT.parent))
        from scripts.run_ms2_worker_campaign import run_campaign

        media = ROOT.parent / "verification/dashboard-result.png"
        image = cv2.imread(str(media))
        expected_size = f"{image.shape[1]}x{image.shape[0]}"
        expected_hash = hashlib.sha256(media.read_bytes()).hexdigest()
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "new-campaign"
            run_campaign(media, out)
            summary = json.loads((out / "summary.json").read_text())
            with (out / "raw.csv").open() as stream:
                rows = list(csv.DictReader(stream))
            self.assertEqual(len(rows), 30)
            for row in rows:
                self.assertEqual(row["resolution"], expected_size)
                self.assertEqual(row["input_sha256"], expected_hash)
                self.assertEqual(row["frames"], "1")
            invalid = Path(tmp) / "undecodable.jpg"
            invalid.write_bytes(b"invalid")
            with self.assertRaisesRegex(ValueError, "Cannot decode"):
                run_campaign(invalid, Path(tmp) / "invalid-campaign")
        self.assertEqual(summary["runCount"], 30)
        self.assertEqual(summary["uniqueRunIds"], 30)
        self.assertEqual(summary["statusCounts"].get("VALID"), 30)
        self.assertEqual(summary["trackingStatusCounts"].get("INSUFFICIENT_EVIDENCE"), 30)
        self.assertEqual(summary["trajectoryStatusCounts"].get("INSUFFICIENT_EVIDENCE"), 30)
        self.assertEqual(sum(summary["riskStatusCounts"].values()), 30)
        self.assertEqual(sum(summary["roadGeometryStatusCounts"].values()), 30)


if __name__ == "__main__":
    unittest.main()

