"""Produce contract fixtures with the installed CPU YOLO worker, using no provider mocks."""
import argparse
import hashlib
import json
import sys
import tempfile
import time
from pathlib import Path

import cv2
import numpy as np

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT))
from worker import server
from ultralytics.utils import ASSETS


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2, allow_nan=False) + "\n", encoding="utf-8")


def generate(out):
    out.mkdir(parents=True, exist_ok=True)
    cases = []
    with tempfile.TemporaryDirectory() as tmp:
        image = Path(tmp) / 'black.png'
        assert cv2.imwrite(str(image), np.zeros((120, 160, 3), dtype=np.uint8))
        video = Path(tmp) / 'repeated-bus.avi'
        bus = cv2.imread(str(ASSETS / 'bus.jpg'))
        if bus is None:
            raise RuntimeError('Pinned Ultralytics package test asset bus.jpg is required')
        size = (480, 640)
        frame = cv2.resize(bus, size)
        writer = cv2.VideoWriter(str(video), cv2.VideoWriter_fourcc(*'MJPG'), 10, size)
        if not writer.isOpened():
            raise RuntimeError('OpenCV MJPG writer unavailable')
        for _ in range(3):
            writer.write(frame)
        writer.release()
        for name, path, function, expected_mode, status in [
            ('black-yolo', image, server.analyze, 'yolo-inference', 'INSUFFICIENT_EVIDENCE'),
            ('black-ms2', image, server.analyze_ms2, 'ms2-parallel-yolo-inference', 'INSUFFICIENT_EVIDENCE'),
            ('clip-yolo', video, server.analyze, 'yolo-inference', 'AVAILABLE'),
            ('clip-ms2', video, server.analyze_ms2, 'ms2-parallel-yolo-inference', 'AVAILABLE'),
        ]:
            started = time.monotonic()
            result = function(path)
            digest = hashlib.sha256(path.read_bytes()).hexdigest()
            assert result['inputSha256'] == digest and result['mode'] == expected_mode
            assert result['trajectoryPrediction']['status'] == status
            write_json(out / (name + '.json'), result)
            cases.append(dict(name=name, source=name, valid=True))
            print(name, 'input_sha256=' + digest, 'bytes=' + str(path.stat().st_size),
                  'frames=' + str(result['processedFrames']), 'mode=' + expected_mode,
                  'trajectory=' + status, 'method=' + str(result['trajectoryPrediction'].get('method')),
                  'wall_seconds=%.6f' % (time.monotonic() - started), flush=True)

    def mutation(name, pointer, **replacement):
        cases.append(dict(name=name, source='black-yolo', valid=False, pointer=pointer, **replacement))

    for field in ['schemaVersion', 'inputSha256', 'evidenceLink', 'mode', 'modelVersion',
                  'detections', 'roadGeometry', 'tracking', 'trajectoryPrediction', 'visualAttentionRisk', 'notice']:
        mutation('missing-' + field, '/' + field)
    for field, value in [
        ('schemaVersion', 'unknown'), ('inputSha256', 'short'), ('evidenceLink', []),
        ('evidenceLink/inputReference', 42), ('evidenceLink/modelVersion', False),
        ('mode', 'experimental'), ('modelVersion', 14), ('detections', {}),
        ('detections', [{'label': 'car', 'confidence': '0.9'}]),
        ('roadGeometry/status', 'unsupported'), ('tracking/method', 42),
        ('trajectoryPrediction/method', ''), ('trajectoryPrediction/method', 'unsupported'),
        ('visualAttentionRisk/level', 8), ('notice', 1),
    ]:
        mutation('invalid-' + field.replace('/', '-') + '-' + str(len(cases)), '/' + field, value=value)
    for name, box in [('missing', None), ('short', [0,0,1]), ('text', [0,0,'1',1])]:
        detection = {'label':'car','confidence':0.9}
        if box is not None:
            detection['bbox']=box
        mutation('bbox-'+name, '/detections', value=[detection])
    write_json(out / 'cases.json', cases)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, default=ROOT / 'backend/target/worker-contract')
    generate(parser.parse_args().output)
