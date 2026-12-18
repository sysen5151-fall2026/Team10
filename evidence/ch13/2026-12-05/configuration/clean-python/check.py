"""Record input, native library provenance and actual CPU inference in the specified venv."""
import argparse
import base64
import hashlib
import json
from importlib import metadata
import site
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument('--source', type=Path, required=True)
parser.add_argument('--output', type=Path, required=True)
args = parser.parse_args()
sys.path.insert(0, str(args.source))
from worker import server
import cv2
import torch
import ultralytics
from ultralytics.utils import ASSETS

def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()

image = ASSETS / 'bus.jpg'
weights = args.source / 'worker/models/yolov8n.pt'
t = time.monotonic()
result = server.analyze(image)
duration = time.monotonic() - t
records = {}
for name in ('opencv-python-headless','opencv-python'):
    try:
        dist = metadata.distribution(name)
    except metadata.PackageNotFoundError:
        continue
    native = next(f for f in dist.files if f.name=='cv2.abi3.so')
    path = dist.locate_file(native)
    actual = hashlib.sha256(path.read_bytes()).digest()
    installed = base64.urlsafe_b64encode(actual).decode().rstrip('=')
    records[name] = {'distVersion':dist.version,'binarySha256':actual.hex(),'matchesWheelRecord':installed==native.hash.value}

checks = {
    'pythonIsolated': sys.base_prefix != sys.prefix and not site.ENABLE_USER_SITE,
    'packageInsideVenv': all(Path(m.__file__).resolve().is_relative_to(Path(sys.prefix).resolve()) for m in (cv2,torch,ultralytics)),
    'identity': sha(image) == result['inputSha256'] == 'c02019c4979c191eb739ddd944445ef408dad5679acab6fd520ef9d434bfbc63',
    'weight': result['modelVersion'] == 'yolov8n-sha256:' + sha(weights) and sha(weights)=='f59b3d833e2ff32e194b5bb8e08d211dc7c5bdf144b90d2c8412c47ccfc83b36',
    'actualInference': result['processedFrames']==1 and result['mode']=='yolo-inference' and result['detectionCounts'].get('bus',0)>=1,
    'matchTestedPrimaryVersions': cv2.__version__=='4.10.0' and torch.__version__=='2.8.0' and ultralytics.__version__=='8.4.155',
    'nativeMatchesTestedHeadlessDistribution': records.get('opencv-python-headless',{}).get('matchesWheelRecord') is True,
}
record={'timeUTC':datetime.now(timezone.utc).isoformat(),'python':sys.version,'executable':sys.executable,
        'sysPrefix':sys.prefix,'userSiteEnabled':site.ENABLE_USER_SITE,'torch':torch.__version__,
        'cv2':cv2.__version__,'ultralytics':ultralytics.__version__,'cv2Record':records,'sha256':sha(image),
        'weightSha256':sha(weights),'elapsedSeconds':round(duration,5),'detections':result['detectionCounts'],
        'checks':checks,'result':'PASS' if all(checks.values()) else 'FAIL'}
args.output.write_text(json.dumps(record,indent=2)+'\n')
print(json.dumps(record))
raise SystemExit(0 if all(checks.values()) else 1)
