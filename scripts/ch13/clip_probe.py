"""IF01 clip probe: a Driver submits one short three-frame clip through the normal API.

Starts the real worker and a packaged backend on a private H2 database, publishes the
selected release through the normal Researcher/Reviewer/Admin decisions, then the
Driver uploads a three-frame AVI and requests analysis. Records frames, bytes and wall time.
Build the backend JAR first (mvn -f backend/pom.xml -DskipTests package).
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
import time
from contextlib import ExitStack

import cv2
import numpy as np
import requests

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--source', required=True, type=Path)
parser.add_argument('--out', required=True, type=Path)
parser.add_argument('--pipeline', choices=['ms2-yolov8n', 'clrnet-yolov8n'], default='ms2-yolov8n')
args = parser.parse_args()
root, out = args.source.resolve(), args.out.resolve()
sys.path.insert(0, str(root / 'scripts/ch13'))
from test_false_answer_workflow import now, port, ready, save, stop

out.mkdir(parents=True, exist_ok=True)
jar = root / 'backend/target/drivescope-backend-0.1.0.jar'
state = {'test': 'IF01-driver-three-frame-clip', 'pipeline': args.pipeline, 'startedUTC': now(), 'requests': []}
try:
    with ExitStack() as stack:
        tmp = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix='if01-clip-'))).resolve()
        worker_port, api_port = port(), port()
        worker_url, api = f'http://127.0.0.1:{worker_port}', f'http://127.0.0.1:{api_port}/api'
        env = dict(os.environ, DRIVESCOPE_STORAGE_ROOT=str(tmp / 'storage'), DRIVESCOPE_WORKER_TOKEN=secrets.token_urlsafe(32),
                   DRIVESCOPE_WORKER_PORT=str(worker_port), DRIVESCOPE_WORKER_URL=worker_url, SERVER_PORT=str(api_port),
                   SPRING_SECURITY_USER_PASSWORD=secrets.token_urlsafe(32),
                   SPRING_DATASOURCE_URL='jdbc:h2:file:' + str(tmp / 'db') + ';DB_CLOSE_ON_EXIT=FALSE')
        # The worker starts in backend/, so resolve any caller-relative overrides here.
        for key in ('DRIVESCOPE_CLRNET_PTH', 'DRIVESCOPE_CLRNET_ONNX'):
            if env.get(key):
                env[key] = str(Path(env[key]).resolve())

        def launch(cmd, name, url):
            stream = stack.enter_context((out / name).open('w'))
            proc = subprocess.Popen(cmd, cwd=root / 'backend', env=env, stdout=stream, stderr=subprocess.STDOUT)
            stack.callback(stop, proc)
            ready(url, proc)
            return proc

        launch([sys.executable, str(root / 'worker/server.py')], 'clip-worker.log', worker_url + '/health')
        launch(['java', '-jar', str(jar)], 'clip-backend.log', api + '/health')
        tokens = {}

        def call(method, path, role=None, expected=200, **kwargs):
            headers = {'Authorization': 'Bearer ' + tokens[role]} if role else {}
            mark = time.monotonic()
            r = requests.request(method, api + path, headers=headers, timeout=30, **kwargs)
            state['requests'].append(dict(method=method, path=path, role=role, status=r.status_code,
                                          seconds=round(time.monotonic() - mark, 5)))
            if r.status_code != expected:
                raise AssertionError((path, expected, r.status_code, r.text[:500]))
            return r.json()

        for role in ['driver', 'reviewer', 'researcher', 'admin']:
            tokens[role] = call('POST', '/auth/login', json={'username': role, 'password': '12345'})['token']

        # Publish the release the Driver will use, through the normal decisions.
        weights = root / 'worker/models/yolov8n.pt'
        version = 'yolov8n-sha256:' + hashlib.sha256(weights.read_bytes()).hexdigest()
        release = call('POST', '/releases', 'researcher', json={'pipeline': args.pipeline, 'modelVersion': version})
        if args.pipeline == 'clrnet-yolov8n':
            lane = json.loads(release['configuration'])['clrnet']
            if lane['adapter'] == 'clrnet-pth-dla34-v1':
                checkpoint = Path(env.get('DRIVESCOPE_CLRNET_PTH', root / 'worker/models/clrnet/culane_dla34.pth'))
            else:
                assert lane['adapter'] == 'clrnet-onnx-v1'
                checkpoint = Path(env.get('DRIVESCOPE_CLRNET_ONNX', root / 'worker/models/clrnet.onnx'))
            assert lane['checkpointSha256'] == hashlib.sha256(checkpoint.read_bytes()).hexdigest()
            state['clrnet'] = lane
        evidence = root / 'evidence/ch13/interface-recheck-01/verified/contract.log'
        call('POST', '/releases/' + release['id'] + '/evaluation', 'researcher',
             json=dict(evidencePath=str(evidence.relative_to(root)), sha256=hashlib.sha256(evidence.read_bytes()).hexdigest(),
                       conclusion='Prior worker contract run. Scope limited to the cases in this log.'))
        call('POST', '/releases/' + release['id'] + '/approve', 'reviewer')
        call('POST', '/releases/' + release['id'] + '/publish', 'admin')

        # Short supported clip: three MJPG frames in an AVI container.
        image = np.full((360, 640, 3), 210, dtype=np.uint8)
        cv2.rectangle(image, (180, 170), (430, 310), (35, 35, 35), -1)
        clip = tmp / 'driver-clip.avi'
        writer = cv2.VideoWriter(str(clip), cv2.VideoWriter_fourcc(*'MJPG'), 10, (640, 360))
        assert writer.isOpened()
        for _ in range(3):
            writer.write(image)
        writer.release()
        clip_bytes = clip.read_bytes()

        vehicle = call('GET', '/vehicles', 'driver')[0]
        started = time.monotonic()
        asset = call('POST', '/assets/upload', 'driver', params={'vehicleId': vehicle['id']},
                     files={'file': (clip.name, clip_bytes, 'video/x-msvideo')})
        job = call('POST', '/jobs', 'driver', json={'assetId': asset['id'], 'modelKey': args.pipeline})
        deadline = time.monotonic() + 180
        while job['status'] not in ('COMPLETED', 'FAILED') and time.monotonic() < deadline:
            time.sleep(0.3)
            job = call('GET', '/jobs/' + job['id'], 'driver')
        wall = time.monotonic() - started
        result_file = tmp / 'storage' / 'outputs' / job['id'] / 'result.json'
        result = json.loads(result_file.read_text()) if result_file.exists() else {}
        digest = hashlib.sha256(clip_bytes).hexdigest()
        stored = next((p for p in (tmp / 'storage').rglob('*') if p.is_file() and p.stat().st_size == len(clip_bytes)
                       and hashlib.sha256(p.read_bytes()).hexdigest() == digest), None)
        state.update(jobId=job['id'], jobStatus=job['status'], error=job.get('errorMessage'),
                     clipBytes=len(clip_bytes), clipSha256=digest,
                     storedBytes=stored.stat().st_size if stored else None,
                     storedSha256=hashlib.sha256(stored.read_bytes()).hexdigest() if stored else None,
                     processedFrames=result.get('processedFrames'), totalFrames=result.get('totalFrames'),
                     frameLatencyP95Seconds=result.get('frameLatencyP95Seconds'),
                     resultBytes=result_file.stat().st_size if result_file.exists() else None,
                     submitToCompleteSeconds=round(wall, 3))
        assert job['status'] == 'COMPLETED', job.get('errorMessage')
        assert result.get('processedFrames') == 3 and result.get('totalFrames') == 3, result
        if args.pipeline == 'clrnet-yolov8n':
            assert result['roadGeometry']['method'] == state['clrnet']['adapter']
            assert result['roadGeometry']['status'] in ('AVAILABLE', 'INSUFFICIENT_EVIDENCE')
            state['laneStatus'] = result['roadGeometry']['status']
        assert stored is not None, 'submitted clip bytes not retained in storage'
        state['result'] = 'PASS'
except Exception as error:
    state.update(result='FAIL', failure=repr(error))
    raise
finally:
    state['endedUTC'] = now()
    save(out / 'clip-run.json', state)
    print(json.dumps({k: v for k, v in state.items() if k != 'requests'}, indent=1))
