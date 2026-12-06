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
state = {'test': 'IF08_release_and_IF14_replay', 'startedUTC': now(),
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
        worker = launch([sys.executable,str(root/'worker/server.py')], 'worker.log', worker_url+'/health')
        boot = ['java','-jar',str(jar)]
        backend = launch(boot, 'backend.log', api+'/health')
        tokens = {}
        def call(method, path, role=None, expected=200, **kwargs):
            headers = {'Authorization':'Bearer '+tokens[role]} if role else {}
            mark = time.monotonic()
            response = requests.request(method,api+path,headers=headers,timeout=20,**kwargs)
            state['requests'].append(dict(method=method,path=path,role=role,status=response.status_code,
                                          requestId=response.headers.get('X-Request-ID'),seconds=round(time.monotonic()-mark,5)))
            if response.status_code != expected:
                raise AssertionError((path, expected, response.status_code, response.text[:500]))
            if expected >= 400:
                state['requests'][-1]['message'] = response.text[:500]
                return
            return response.json()
        for role in ['driver','reviewer','researcher','admin']:
            tokens[role] = call('POST','/auth/login',json={'username':role,'password':'12345'})['token']
        vehicle = call('GET','/vehicles','driver')[0]
        asset = call('POST','/assets/upload','driver',params={'vehicleId':vehicle['id']},
                     files={'file':(image.name,image.read_bytes(),'image/png')})
        assert asset['vehicleId'] == vehicle['id']
        body = {'assetId':asset['id'], 'modelKey':'ms2-yolov8n'}
        call('POST','/jobs','driver',expected=400,json=body)
        weights = root/'worker/models/yolov8n.pt'
        version = 'yolov8n-sha256:'+hashlib.sha256(weights.read_bytes()).hexdigest()
        candidate = call('POST','/releases','researcher',json={'pipeline':body['modelKey'],'modelVersion':version})
        path = '/releases/'+candidate['id']
        call('POST',path+'/publish','admin',expected=400)
        call('POST',path+'/approve','driver',expected=403)
        assert call('POST',path+'/approve','reviewer')['status']=='APPROVED'
        published = call('POST',path+'/publish','admin')
        assert published['status']=='PUBLISHED'
        def complete(job):
            deadline=time.monotonic()+120
            while job['status'] not in ('COMPLETED','FAILED') and time.monotonic()<deadline:
                time.sleep(.4)
                job=call('GET','/jobs/'+job['id'],'researcher')
            assert job['status']=='COMPLETED', job.get('errorMessage')
            return job['id']
        original=complete(call('POST','/experiments','researcher',json=body))
        route='/experiments/'+original
        snapshot=call('GET',route,'researcher')
        assert snapshot['inputSha256']==state['inputSha256']
        stop(backend)
        launch(boot,'backend-after.log',api+'/health')
        assert published in call('GET','/releases','reviewer')
        assert snapshot==call('GET',route,'researcher')
        replay=complete(call('POST',route+'/replay','researcher'))
        repeat=call('GET','/experiments/'+replay,'researcher')
        assert repeat['replayOf']==original and isinstance(repeat['changedResultFields'],list)
        save(out/'original.json',snapshot)
        save(out/'replay.json',repeat)
        stored=next(p for p in (tmp/'storage').rglob('*') if p.is_file() and p.suffix=='.png' and hashlib.sha256(p.read_bytes()).hexdigest()==state['inputSha256'])
        stored.write_bytes(stored.read_bytes()+b'changed')
        call('POST',route+'/replay','researcher',expected=400)
        stored.write_bytes(image.read_bytes())
        stop(worker)
        altered = tmp/'version-mismatch.pt'
        altered.write_bytes(weights.read_bytes()+b'checkpoint-identity-test')
        env['DRIVESCOPE_YOLO_WEIGHTS']=str(altered)
        launch([sys.executable,str(root/'worker/server.py')], 'worker-different-version.log', worker_url+'/health')
        call('POST',route+'/replay','researcher',expected=400)
        assert 'Published detector differs' in state['requests'][-1]['message']
        state.update(result='PASS',release=published,experimentId=original,replayId=replay,changedFields=repeat['changedResultFields'])
except Exception as error:
    state.update(result='FAIL',failure=repr(error))
    raise
finally:
    state.update(endedUTC=now(),elapsedSeconds=round(time.monotonic()-started,4))
    save(out/'run.json',state)
