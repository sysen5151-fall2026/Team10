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
parser.add_argument('--interface-checks',action='store_true')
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
        if args.interface_checks:
            from interface_workloads import serial_image_campaign
            state['campaign']=serial_image_campaign(call,vehicle['id'],version,out)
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
        restarted=launch(boot,'backend-after.log',api+'/health')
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
        moved=stored.with_suffix('.held')
        stored.rename(moved)
        try:
            call('POST',route+'/replay','researcher',expected=400)
            assert 'configuration or input unavailable' in state['requests'][-1]['message']
        finally:
            moved.rename(stored)
        stop(worker)
        altered = tmp/'version-mismatch.pt'
        altered.write_bytes(weights.read_bytes()+b'checkpoint-identity-test')
        env['DRIVESCOPE_YOLO_WEIGHTS']=str(altered)
        changed_worker=launch([sys.executable,str(root/'worker/server.py')], 'worker-different-version.log', worker_url+'/health')
        call('POST',route+'/replay','researcher',expected=400)
        assert 'Published detector differs' in state['requests'][-1]['message']
        call('GET','/experiments/00000000-0000-0000-0000-000000000000','researcher',expected=400)
        missing=stored.with_suffix('.held')
        stored.rename(missing)
        try:
            call('POST',route+'/replay','researcher',expected=400)
        finally:
            missing.rename(stored)
        stop(changed_worker)
        from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
        from threading import Event, Thread
        inference_received=Event()
        fixture=json.loads((tmp/'storage'/'outputs'/original/'result.json').read_text())
        boundary_payload=[None]
        block_write=[False]
        class SilentWorker(BaseHTTPRequestHandler):
            def do_GET(self):
                time.sleep(10)
            def do_POST(self):
                if boundary_payload[0] is not None:
                    request=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
                    if block_write[0]:
                        (tmp/'storage'/'outputs'/request['jobId']/'result.json').mkdir(parents=True)
                    payload=boundary_payload[0]
                    self.send_response(200)
                    self.send_header('Content-Length',str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                    return
                inference_received.set()
                time.sleep(10)
        stalled=ThreadingHTTPServer(('127.0.0.1',worker_port),SilentWorker)
        Thread(target=stalled.serve_forever,daemon=True).start()
        stack.callback(stalled.server_close)
        stack.callback(stalled.shutdown)
        call('POST',route+'/replay','researcher',expected=400)
        if args.interface_checks:
            call('GET','/llm/status','admin',expected=503)
            state['resultBoundary']=[]
            for length,io_failure in [(900000,False),(900001,False),(900000,True)]:
                fixture['boundaryPadding']=''
                encoded=json.dumps(fixture,separators=(',',':')).encode()
                fixture['boundaryPadding']='x'*(length-len(encoded))
                boundary_payload[0]=json.dumps(fixture,separators=(',',':')).encode()
                assert len(boundary_payload[0])==length
                block_write[0]=io_failure
                job=call('POST','/jobs','driver',json=body)
                limit=time.monotonic()+30
                while job['status'] not in ('COMPLETED','FAILED') and time.monotonic()<limit:
                    time.sleep(.15)
                    job=call('GET','/jobs/'+job['id'],'reviewer')
                expected='FAILED' if io_failure or length>900000 else 'COMPLETED'
                assert job['status']==expected,(job['status'],job.get('errorMessage'))
                if expected=='FAILED':
                    assert job['resultJson'] is None
                if io_failure:
                    (tmp/'storage'/'outputs'/job['id']/'result.json').rmdir()
                state['resultBoundary'].append(dict(chars=length,ioFailure=io_failure,status=job['status'],jobId=job['id'],error=job.get('errorMessage')))
            boundary_payload[0]=None
        interrupted=call('POST','/jobs','driver',json=body)['id']
        assert inference_received.wait(8)
        restarted.kill()
        restarted.wait()
        residue=tmp/'storage'/'outputs'/interrupted/'result.json'
        residue.parent.mkdir(parents=True,exist_ok=True)
        residue.write_text('incomplete output fixture')
        recovered=launch(boot,'backend-recovery.log',api+'/health')
        job=call('GET','/jobs/'+interrupted,'driver')
        assert job['status']=='FAILED' and not residue.exists() and job['resultJson'] is None
        state['interruptedJobId']=interrupted
        decision={'reason':'Governance integration test'}
        disposition='/assets/'+asset['id']+'/disposition/'
        call('POST',disposition+'ARCHIVE','driver',expected=403,json=decision)
        call('POST',disposition+'ARCHIVE','admin',json=decision)
        output=tmp/'storage'/'outputs'/original/'result.json'
        output.unlink()
        call('GET','/files/jobs/'+original,'reviewer',expected=404)
        output.mkdir()
        blocker=output/'injected-file-failure'
        blocker.touch()
        call('POST',disposition+'DELETE','admin',expected=503,json=decision)
        call('GET',route,'researcher',expected=403)
        stop(recovered)
        blocker.unlink()
        output.rmdir()
        launch(boot,'backend-delete-recovery.log',api+'/health')
        deadline=time.monotonic()+15
        while stored.exists() and time.monotonic()<deadline:
            time.sleep(.1)
        assert not stored.exists()
        state['authorizedDeleteRecovered']=True
        state.update(result='PASS',release=published,experimentId=original,replayId=replay,changedFields=repeat['changedResultFields'])
except Exception as error:
    state.update(result='FAIL',failure=repr(error))
    raise
finally:
    state.update(endedUTC=now(),elapsedSeconds=round(time.monotonic()-started,4))
    save(out/'run.json',state)
