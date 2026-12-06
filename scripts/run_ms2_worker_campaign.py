#!/usr/bin/env python3
"""Record 30 independent MS2 inferences against a single decoded image."""
import argparse
import csv
import hashlib
import json
import sys
import time
import uuid
from collections import Counter
from pathlib import Path

import cv2

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))
from worker.server import analyze_ms2

FIELDS = [
    'run_id', 'date_utc', 'input_path', 'input_sha256', 'frames', 'resolution',
    'status', 'error', 'wall_seconds', 'model_version', 'tracking_status',
    'trajectory_status', 'risk_status', 'risk_level', 'road_geometry_status',
    'fallback', 'insufficient_evidence', 'clock', 'input_validation',
    'road_user_detection_tracking_branch', 'drivable_area_estimation_branch',
    'parallel_branch_wall_time', 'sync_wait_join', 'trajectory_risk',
    'result_integration', 'end_to_end_worker',
]


def run_campaign(media, output):
    image = cv2.imread(str(media))
    if image is None:
        raise ValueError(f'Cannot decode campaign input image: {media}')
    height, width = image.shape[:2]
    digest = hashlib.sha256(media.read_bytes()).hexdigest()
    output.mkdir(parents=True, exist_ok=True)
    rows = []
    with (output / 'raw.csv').open('w', newline='') as stream:
        writer = csv.DictWriter(stream, fieldnames=FIELDS)
        writer.writeheader()
        for index in range(1, 31):
            row = {
                'run_id': f'MS2-{index:03d}-{uuid.uuid4().hex[:8]}',
                'date_utc': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                'input_path': str(media), 'input_sha256': digest, 'resolution': f'{width}x{height}',
                'status': 'FAILED', 'fallback': 0, 'insufficient_evidence': 0,
            }
            started = time.monotonic()
            try:
                result = analyze_ms2(media)
                if result['inputSha256'] != digest:
                    raise ValueError('Campaign input changed during measurement')
                row.update(result['timing'])
                row.update({
                    'frames': result['processedFrames'], 'model_version': result['modelVersion'],
                    'tracking_status': result['tracking']['status'],
                    'trajectory_status': result['trajectoryPrediction']['status'],
                    'risk_status': result['visualAttentionRisk']['status'],
                    'risk_level': result['visualAttentionRisk']['level'],
                    'road_geometry_status': result['roadGeometry']['status'],
                    'fallback': int(any(w['code'] == 'LANE_MODEL_FALLBACK' for w in result['warnings'])),
                    'insufficient_evidence': int(any(result[k]['status'] == 'INSUFFICIENT_EVIDENCE'
                                                    for k in ['tracking', 'trajectoryPrediction', 'visualAttentionRisk', 'roadGeometry'])),
                    'status': 'VALID',
                })
            except Exception as exc:
                row['error'] = f'{type(exc).__name__}: {exc}'
            row['wall_seconds'] = round(time.monotonic() - started, 6)
            writer.writerow(row)
            stream.flush()
            rows.append(row)
            (output / (row['run_id'] + '.json')).write_text(json.dumps(row, indent=2))

    summary = {
        'runCount': len(rows), 'uniqueRunIds': len({r['run_id'] for r in rows}),
        'inputPaths': [str(media)], 'inputSha256': digest, 'resolution': f'{width}x{height}',
        'fallbackCount': sum(r['fallback'] for r in rows),
        'insufficientEvidenceCount': sum(r['insufficient_evidence'] for r in rows),
    }
    for key, column in [
        ('statusCounts', 'status'), ('trackingStatusCounts', 'tracking_status'),
        ('trajectoryStatusCounts', 'trajectory_status'), ('riskStatusCounts', 'risk_status'),
        ('riskLevelCounts', 'risk_level'), ('roadGeometryStatusCounts', 'road_geometry_status'),
    ]:
        summary[key] = dict(Counter(r[column] for r in rows if column in r))
    (output / 'summary.json').write_text(json.dumps(summary, indent=2))
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, help='Image for repeated inference')
    parser.add_argument('--output', type=Path, default=ROOT / 'artifacts/ms2_worker_campaign')
    args = parser.parse_args()
    media = args.input or next((ROOT / 'backend/data/storage').rglob('samples/CAM_FRONT/*.jpg'),
                               ROOT / 'verification/dashboard-result.png')
    summary = run_campaign(media, args.output)
    print(args.output / 'raw.csv', json.dumps(summary))
    raise SystemExit(0 if summary['statusCounts'] == {'VALID': 30} else 1)
