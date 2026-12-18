"""Prototype checks for F2.2 using the pinned YOLO weights and actual worker outputs."""
import hashlib
import sys
from pathlib import Path

import numpy as np
import unittest
import ultralytics

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from worker import server


class FunctionalRequirementsTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        image = Path(ultralytics.__file__).parent / "assets" / "bus.jpg"
        cls.street_scene = server.analyze(image)
        cls.input_sha256 = hashlib.sha256(image.read_bytes()).hexdigest()

    def test_3_2_1_analyze_returns_detections(self):
        result = self.street_scene
        self.assertEqual(result["inputSha256"], self.input_sha256)
        buses = [d for d in result["detections"] if d["label"] == "bus"]
        self.assertTrue(buses)
        for bus in buses:
            left, top, right, bottom = bus["bbox"]
            self.assertTrue(0 <= left < right and 0 <= top < bottom)
            self.assertTrue(0 < bus["confidence"] <= 1)

    def test_3_2_2_geometry_reports_insufficient_evidence(self):
        geometry = server.road_geometry(np.zeros((240, 320, 3), dtype=np.uint8))
        self.assertEqual(geometry["status"], "INSUFFICIENT_EVIDENCE")
        self.assertFalse(geometry.get("polygon"))
        self.assertTrue(geometry["reason"])

    def test_3_2_3_tracking_requires_temporal_observations(self):
        self.assertEqual(self.street_scene["processedFrames"], 1)
        self.assertEqual(self.street_scene["tracking"]["status"], "INSUFFICIENT_EVIDENCE")

    def test_3_2_5_result_exposes_status_and_limitations(self):
        trajectory = self.street_scene["trajectoryPrediction"]
        self.assertEqual(trajectory["status"], "INSUFFICIENT_EVIDENCE")
        self.assertTrue(trajectory["reason"])
        self.assertIn("advisory", self.street_scene["notice"].lower())
