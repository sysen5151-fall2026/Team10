"""Exercise a saved MS2 job via the normal Driver and Reviewer API with a private database."""
import argparse
import datetime
import hashlib
import json
import os
import re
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

def db_precision(value):
    """Normalize ISO instants to the microsecond value that the database retains."""
    if isinstance(value, dict): return {k: db_precision(v) for k, v in value.items()}
    if isinstance(value, list): return [db_precision(v) for v in value]
    if isinstance(value, float): return round(value, 6)
    m = re.fullmatch(r'(\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d)(?:\.(\d+))?Z', value) if isinstance(value, str) else None
    if not m: return value
    # H2 rounds (not truncates) the nanosecond fraction to microseconds, e.g. .961121609 -> .961122
    seconds = int(datetime.datetime.fromisoformat(m.group(1)).replace(tzinfo=datetime.timezone.utc).timestamp())
    nanos = int((m.group(2) or '').ljust(9, '0')[:9])
    return seconds * 1_000_000 + (nanos + 500) // 1000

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
        evidence = root/'evidence/ch13/interface-recheck-01/verified/contract.log'
        manifest = dict(evidencePath=str(evidence.relative_to(root)),sha256=hashlib.sha256(evidence.read_bytes()).hexdigest(),
                        conclusion='Prior worker contract run. Scope limited to the cases in this log.')
        assert json.loads(call('POST',path+'/evaluation','researcher',json=manifest)['evaluationManifest'])==manifest
        permission_path='/experiments/permissions/'+asset['id']
        permission=dict(datasetVersion='integration-fixture-v1',permittedUse='Synthetic test record for this isolated run only',
                        authorityReference='Test fixture in scripts/ch13/governance_workflow.py')
        call('POST',permission_path,'driver',expected=403,json=permission)
        first_permission=call('POST',permission_path,'admin',json=permission)
        assert first_permission['revision']==1
        call('POST',path+'/publish','admin',expected=400)
        call('POST',path+'/approve','driver',expected=403)
        assert call('POST',path+'/approve','reviewer')['status']=='APPROVED'
        published = call('POST',path+'/publish','admin')
        assert published['status']=='PUBLISHED'
        if args.interface_checks:
            from interface_workloads import serial_image_campaign
            state['campaign']=serial_image_campaign(call,vehicle['id'],version,out)
            cases=[]
            for episode in json.loads((out/'image-episodes.json').read_text())[:5]:
                job_id=episode['jobId']
                file=tmp/'storage'/'outputs'/job_id/'result.json'
                digest=hashlib.sha256(file.read_bytes()).hexdigest()
                reason='Check insufficient visual evidence for '+job_id
                review=call('POST','/reviews','driver',json=dict(jobId=job_id,feedbackType='OTHER',reason=reason))
                url='/reviews/'+review['id']
                correction=dict(summary='Independent synthetic review '+job_id,riskLevel='UNKNOWN')
                call('PUT',url+'/correction','driver',expected=403,json=correction)
                saved=call('PUT',url+'/correction','reviewer',json=correction)
                support=call('GET',url+'/support','reviewer')
                call('GET',url+'/support','driver',expected=403)
                assert (support['issue'],support['analysisId'],support['analysisStatus'])==(reason,job_id,'COMPLETED')
                assert support['responsibleFunction'].startswith('F4 ') and saved['correctedSummary']==correction['summary']
                cases.append(dict(jobId=job_id,reviewId=review['id'],digest=digest,summary=correction['summary']))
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
        if args.interface_checks:
            serial_id=complete(call('POST','/experiments','researcher',json=dict(assetId=asset['id'],modelKey='yolov8n')))
        stop(backend)
        restarted=launch(boot,'backend-after.log',api+'/health')
        releases=call('GET','/releases','reviewer')
        # H2 stores TIMESTAMP at microsecond precision; Instant.now() carries nanoseconds on Linux.
        # Compare readback by record identity and at stored precision, and keep every differing field.
        match=[r for r in releases if r['id']==published['id']]
        assert match, 'published release missing after restart'
        state['releaseReadbackDiff']={k:[published.get(k),match[0].get(k)] for k in set(published)|set(match[0]) if published.get(k)!=match[0].get(k)}
        assert db_precision(match[0])==db_precision(published), state['releaseReadbackDiff']
        assert db_precision(snapshot['researchPermission'])==db_precision(first_permission)
        assert snapshot==call('GET',route,'researcher')
        if args.interface_checks:
            serial_replay=complete(call('POST','/experiments/'+serial_id+'/replay','researcher'))
            serial_snapshot=call('GET','/experiments/'+serial_replay,'researcher')
            assert serial_snapshot['replayOf']==serial_id and db_precision(serial_snapshot['researchPermission'])==db_precision(first_permission)
            state['serialReplay']=dict(original=serial_id,replay=serial_replay)
            reviews={r['id']:r for r in call('GET','/reviews','reviewer')}
            for case in cases:
                file=tmp/'storage'/'outputs'/case['jobId']/'result.json'
                assert hashlib.sha256(file.read_bytes()).hexdigest()==case['digest']
                assert reviews[case['reviewId']]['correctedSummary']==case['summary']
            state['restartReviewCases']=cases
        replay=complete(call('POST',route+'/replay','researcher'))
        repeat=call('GET','/experiments/'+replay,'researcher')
        assert repeat['replayOf']==original and isinstance(repeat['changedResultFields'],list)
        save(out/'original.json',snapshot)
        save(out/'replay.json',repeat)
        assert db_precision(repeat['researchPermission'])==db_precision(first_permission)
        permission['datasetVersion']='integration-fixture-v2'
        assert call('POST',permission_path,'admin',json=permission)['revision']==2
        call('POST',route+'/replay','researcher',expected=400)
        assert 'permission revision changed' in state['requests'][-1]['message']
        assert db_precision(call('GET',route,'researcher')['researchPermission'])==db_precision(first_permission)
        state.update(permissionRevision=1)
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
        second = call('POST','/releases','researcher',json={'pipeline':'yolov8n','modelVersion':'yolov8n-sha256:'+hashlib.sha256(altered.read_bytes()).hexdigest()})
        other='/releases/'+second['id']
        call('POST',other+'/reject','driver',expected=403,json={'reason':'Test decision'})
        rejected=call('POST',other+'/reject','reviewer',json={'reason':'Test candidate has no attached evaluation'})
        assert rejected['status']=='REJECTED' and rejected['rejectedBy'] and rejected['rejectedAt']
        call('POST',other+'/publish','admin',expected=400)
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
        assert job['analysisOutcome']=='FAILED'
        ticket=call('POST','/reviews','driver',json=dict(jobId=interrupted,feedbackType='OTHER',reason='Interrupted inference'))
        ticket_path='/reviews/'+ticket['id']
        support=call('GET',ticket_path+'/support','reviewer')
        assert support['analysisId']==interrupted and support['analysisStatus']=='FAILED' and support['failure']==job['errorMessage']
        state['failureSupport']=support
        for status in ('CONFIRMED','CLOSED'):
            call('POST',ticket_path+'/decision','reviewer',json=dict(status=status,resolution='Test fault accounted for'))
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
        assert db_precision(rejected) in db_precision(call('GET','/releases','reviewer'))
        state['rejectedRelease']=rejected
        state['authorizedDeleteRecovered']=True
        state.update(result='PASS',release=published,experimentId=original,replayId=replay,changedFields=repeat['changedResultFields'])
except Exception as error:
    state.update(result='FAIL',failure=repr(error))
    raise
finally:
    state.update(endedUTC=now(),elapsedSeconds=round(time.monotonic()-started,4))
    save(out/'run.json',state)
