"""Exercise a saved MS2 job via the normal Driver and Reviewer API with a private database."""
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

import requests

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--source', required=True, type=Path, help='Checked-out application with a packaged backend JAR')
parser.add_argument('--out', required=True, type=Path)
args = parser.parse_args()
root, out = args.source.resolve(), args.out.resolve()
sys.path.insert(0, str(root / 'scripts/ch13'))
from test_false_answer_workflow import now, port, ready, save, stop

out.mkdir(parents=True, exist_ok=True)
if (out / 'run.json').exists():
    raise ValueError('Choose a fresh output folder')
jar = root / 'backend/target/drivescope-backend-0.1.0.jar'
image = root / 'verification/dashboard-result.png'
state = {'test': 'ms2_http_persisted_job_after_restart', 'startedUTC': now(),
         'jarSha256': hashlib.sha256(jar.read_bytes()).hexdigest(), 'input': 'verification/dashboard-result.png',
         'inputSha256': hashlib.sha256(image.read_bytes()).hexdigest(), 'requests': [], 'processes': []}
started = time.monotonic()
try:
    with ExitStack() as stack:
        tmp = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix='ms2-http-'))).resolve()
        worker_port, api_port = port(), port()
        worker_url, api = f'http://127.0.0.1:{worker_port}', f'http://127.0.0.1:{api_port}/api'
        env = dict(os.environ, DRIVESCOPE_STORAGE_ROOT=str(tmp/'storage'), DRIVESCOPE_WORKER_TOKEN=secrets.token_urlsafe(32),
                   DRIVESCOPE_WORKER_PORT=str(worker_port), DRIVESCOPE_WORKER_URL=worker_url, SERVER_PORT=str(api_port),
                   SPRING_SECURITY_USER_PASSWORD=secrets.token_urlsafe(32),
                   SPRING_DATASOURCE_URL='jdbc:h2:file:'+str(tmp/'db')+';DB_CLOSE_ON_EXIT=FALSE')
        def launch(cmd, name, url):
            stream = stack.enter_context((out/name).open('w'))
            proc = subprocess.Popen(cmd, cwd=root/'backend', env=env, stdout=stream, stderr=subprocess.STDOUT)
            stack.callback(stop, proc)
            state['processes'].append({'log':name, 'pid':proc.pid, 'command':cmd, 'healthUrl':url})
            ready(url, proc)
            return proc
        launch([sys.executable,str(root/'worker/server.py')], 'worker.log', worker_url+'/health')
        boot = ['java','-jar',str(jar)]
        backend = launch(boot, 'backend.log', api+'/health')
        tokens = {}
        def call(method, path, role=None, **kwargs):
            headers = {'Authorization':'Bearer '+tokens[role]} if role else {}
            mark = time.monotonic()
            response = requests.request(method,api+path,headers=headers,timeout=20,**kwargs)
            state['requests'].append(dict(method=method,path=path,role=role,status=response.status_code,
                                          requestId=response.headers.get('X-Request-ID'),seconds=round(time.monotonic()-mark,5)))
            response.raise_for_status()
            return response.json()
        for role in ['driver','reviewer']:
            tokens[role] = call('POST','/auth/login',json={'username':role,'password':'12345'})['token']
        vehicle = call('GET','/vehicles','driver')[0]
        asset = call('POST','/assets/upload','driver',params={'vehicleId':vehicle['id']},
                     files={'file':(image.name,image.read_bytes(),'image/png')})
        assert asset['vehicleId'] == vehicle['id']
        job = call('POST','/jobs','driver',json={'assetId':asset['id'],'modelKey':'ms2-yolov8n'})
        state.update(vehicleId=vehicle['id'],assetId=asset['id'],jobId=job['id'],submitRequestId=state['requests'][-1]['requestId'])
        route = '/jobs/'+job['id']
        end = time.monotonic()+120
        while job['status'] not in ('COMPLETED','FAILED') and time.monotonic()<end:
            time.sleep(.25)
            job = call('GET',route,'reviewer')
        assert job['status']=='COMPLETED', (job['status'],job.get('errorMessage'))
        detail = call('GET',route,'reviewer')
        result = json.loads(detail['resultJson'])
        assert result['mode']=='ms2-parallel-yolo-inference'
        assert result['inputSha256']==state['inputSha256']
        assert result['trajectoryPrediction']['method']=='constant-image-velocity-v1'
        stored = call('GET','/files/jobs/'+job['id'],'reviewer')
        assert stored==result
        save(out/'reviewer-result.json',result)
        stop(backend)
        restarted = launch(boot,'backend-after.log',api+'/health')
        restored = call('GET',route,'reviewer')
        assert backend.pid != restarted.pid and restored['status']=='COMPLETED'
        assert json.loads(restored['resultJson']) == result
        state.update(result='PASS',status=restored['status'],modelKey=detail['modelKey'],mode=result['mode'],
                     processedFrames=result['processedFrames'],trajectory=result['trajectoryPrediction']['status'],
                     trajectoryMethod=result['trajectoryPrediction']['method'],afterRestartSameResult=True,storedFileMatchesApi=True)
except Exception as error:
    state.update(result='FAIL',failure=repr(error))
    raise
finally:
    state.update(endedUTC=now(),elapsedSeconds=round(time.monotonic()-started,4))
    save(out/'run.json',state)
