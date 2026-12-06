import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch
import cv2
import numpy as np
worker_path=Path(__file__).resolve().parents[1]/'server.py'
sys.path.insert(0,str(worker_path.parent))
spec=importlib.util.spec_from_file_location('drivescope_worker',worker_path)
worker=importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)

class InferenceTests(unittest.TestCase):
    def test_attention_uses_frame_height_when_lane_geometry_is_insufficient(self):
        box = SimpleNamespace(cls=[0], conf=[0.9], xyxy=[[40, 200, 120, 335]])
        prediction = SimpleNamespace(boxes=[box], names={0: 'person'})
        with tempfile.TemporaryDirectory() as tmp, patch.object(worker.MODEL, 'predict', return_value=[prediction]):
            path = Path(tmp) / 'unmarked.png'
            for height, expected in [(360, 'HIGH'), (720, 'LOW')]:
                cv2.imwrite(str(path), np.zeros((height, 640, 3), dtype=np.uint8))
                for analyze in (worker.analyze, worker.analyze_ms2):
                    with self.subTest(height=height, pipeline=analyze.__name__):
                        result = analyze(path)
                        self.assertEqual(result['roadGeometry']['status'], 'INSUFFICIENT_EVIDENCE')
                        self.assertEqual(result['visualAttentionRisk']['level'], expected)

    def test_actual_image_and_three_frame_video(self):
        with tempfile.TemporaryDirectory() as tmp:
            source=Path(tmp)/'road.jpg'
            image=np.full((360,640,3),210,dtype=np.uint8)
            cv2.rectangle(image,(180,170),(430,310),(35,35,35),-1)
            cv2.imwrite(str(source),image)
            result=worker.analyze(source)
            self.assertEqual(result['mode'],'yolo-inference')
            self.assertEqual(result['processedFrames'],1)
            self.assertTrue(result['modelVersion'].startswith('yolov8n-sha256:'))
            self.assertIn(result['roadGeometry']['status'],{'AVAILABLE','INSUFFICIENT_EVIDENCE'})
            self.assertEqual(result['tracking']['status'],'INSUFFICIENT_EVIDENCE')
            self.assertEqual(result['trajectoryPrediction']['status'],'INSUFFICIENT_EVIDENCE')
            self.assertIn(result['visualAttentionRisk']['level'],{'LOW','MEDIUM','HIGH','UNKNOWN'})
            video=Path(tmp)/'short.avi'
            writer=cv2.VideoWriter(str(video),cv2.VideoWriter_fourcc(*'MJPG'),10,(640,360))
            self.assertTrue(writer.isOpened())
            for _ in range(3):writer.write(image)
            writer.release()
            result=worker.analyze(video)
            self.assertEqual(result['processedFrames'],3)
            self.assertEqual(result['totalFrames'],3)
            self.assertGreater(result['frameLatencyP95Seconds'],0)
            self.assertIn(result['tracking']['status'],{'AVAILABLE','INSUFFICIENT_EVIDENCE'})
    def test_invalid_image_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            image=Path(tmp)/'bad.jpg';image.write_text('not an image')
            with self.assertRaises(ValueError):worker.analyze(image)

if __name__=='__main__':unittest.main()
