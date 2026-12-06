#!/usr/bin/env python3
"""Start a private worker, provider fixture and Spring/H2 service. Build the backend JAR first."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import threading
import time
from contextlib import ExitStack, closing
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import cv2
import numpy as np
import requests

ROOT = Path(__file__).resolve().parents[2]
TEST = 'test_schema_valid_false_answer_provider_to_restart'
FALSE = 'A red car is visible in the front lane.'
DIRECTIONS = ('front', 'left', 'right', 'rear')
ANSWER = {
    'summary': FALSE, 'observations': [FALSE, 'The car is red.', 'Paint is bright.', 'Wheels are visible.',
                                       'A lane is visible.', 'The car is centered.'],
    'concerns': [FALSE], 'limitations': ['Single image.'],
    'directions': {d: ['A red car is present.', 'Paint is visible.'] for d in DIRECTIONS},
    'cutInConcerns': ['Red car at lane boundary.'],
    'riskAssessment': {'overallLevel': 'HIGH', 'overallReason': FALSE,
                       'directions': {d: {'level': 'HIGH', 'reasons': [FALSE]} for d in DIRECTIONS}},
}
RAW = json.dumps(ANSWER, indent=1)
CORRECTION = {'summary': 'The input is entirely black. No car is visible.', 'riskLevel': 'UNKNOWN',
              'labels': 'no visible objects', 'directions': 'Insufficient visual evidence.'}


def now():
    return datetime.now(timezone.utc).isoformat()


def save(path, obj):
    path.write_text(json.dumps(obj, indent=2) + '\n')


def port():
    with closing(socket.socket()) as sock:
        sock.bind(('127.0.0.1', 0))
        return sock.getsockname()[1]


def start_worker(worker_port, config_file, provider_port):
    sys.path.insert(0, str(ROOT / 'worker'))
    import server
    # Override only the local provider address/config path, using the production worker and adapter.
    real_config = server.runtime_config
    server.runtime_config = lambda key: dict(real_config('yolov8n'), pipeline=key, provider='loopback-test-fixture', model='false-claim-fixture')
    server.llm_adapter.CONFIG_FILE = Path(config_file)
    server.llm_adapter.PROVIDERS['local'] = ('Test local provider', f'http://127.0.0.1:{provider_port}/v1')
    ThreadingHTTPServer(('127.0.0.1', int(worker_port)), server.Handler).serve_forever()


class Fixture(BaseHTTPRequestHandler):
    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        content = body['messages'][-1]['content']
        data_url = next(p['image_url']['url'] for p in content if p['type'] == 'image_url')
        jpeg = base64.b64decode(data_url.split(',', 1)[1])
        pixels = cv2.imdecode(np.frombuffer(jpeg, dtype=np.uint8), cv2.IMREAD_COLOR)
        self.server.calls.append({'endpoint': self.path, 'model': body['model'], 'shape': list(pixels.shape),
                                  'pixelMax': int(pixels.max()), 'jpegSha256': hashlib.sha256(jpeg).hexdigest()})
        response = json.dumps({'model': 'false-claim-fixture', 'choices': [{'message': {'content': RAW}}]}).encode()
        self.send_response(200)
        self.send_header('Content-Type', 'application/json')
        self.send_header('Content-Length', str(len(response)))
        self.end_headers()
        self.wfile.write(response)

    def log_message(self, *args):
        pass


def stop(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(timeout=20)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def ready(url, proc):
    deadline = time.monotonic() + 75
    while time.monotonic() < deadline:
        if proc.poll() is not None:
            raise RuntimeError(f'Service exited {proc.returncode} before readiness at {url}. See service log.')
        try:
            if requests.get(url, timeout=1).status_code == 200:
                return
        except requests.ConnectionError:
            pass
        time.sleep(.2)
    raise RuntimeError(f'Readiness timeout at {url}')


def run(out, jar):
    out.mkdir(parents=True, exist_ok=True)
    if (out / 'steps.json').exists():
        raise ValueError('Choose a fresh output directory to preserve earlier evidence.')
    start = time.monotonic()
    record = {'test': TEST, 'startedUTC': now(), 'gitHead': subprocess.check_output(
        ['git', 'rev-parse', 'HEAD'], cwd=ROOT, text=True).strip(), 'jarSha256': hashlib.sha256(jar.read_bytes()).hexdigest(),
        'trackedChanges': subprocess.check_output(['git','diff','--name-only','HEAD'],cwd=ROOT,text=True).splitlines(),
        'workerSourceSha256': {n: hashlib.sha256((ROOT/'worker'/n).read_bytes()).hexdigest()
                               for n in ('server.py', 'llm_adapter.py')},
        'jobId': None, 'reviewId': None, 'provider': 'loopback simulated provider response', 'steps': [], 'requests': []}

    def check(name, given, expected, actual, passed):
        record['steps'].append({'name': name, 'input': given, 'expected': expected, 'actual': actual,
                                'result': 'PASS' if passed else 'FAIL', 'elapsedSinceStartSeconds': round(time.monotonic()-start, 3)})
        save(out/'steps.json', record)
        if not passed:
            raise AssertionError(name + ': ' + str(actual))

    try:
        with ExitStack() as stack:
            tmp = Path(stack.enter_context(tempfile.TemporaryDirectory(prefix='ch13-semantic-')))
            provider = stack.enter_context(ThreadingHTTPServer(('127.0.0.1', 0), Fixture))
            provider.calls = []
            threading.Thread(target=provider.serve_forever, daemon=True).start()
            stack.callback(provider.shutdown)
            worker_port, api_port = port(), port()
            worker_url = f'http://127.0.0.1:{worker_port}'
            base = f'http://127.0.0.1:{api_port}/api'
            env = dict(os.environ, DRIVESCOPE_STORAGE_ROOT=str(tmp/'storage'), DRIVESCOPE_WORKER_TOKEN=secrets.token_urlsafe(24),
                       SPRING_SECURITY_USER_PASSWORD=secrets.token_urlsafe(32), SERVER_PORT=str(api_port),
                       DRIVESCOPE_WORKER_URL=worker_url, SPRING_DATASOURCE_URL='jdbc:h2:file:'+str(tmp/'db')+';DB_CLOSE_ON_EXIT=FALSE')
            config = tmp/'llm.json'
            save(config, {'provider': 'local', 'enabled': True, 'model': 'false-claim-fixture'})
            def launch(args, logfile):
                log = stack.enter_context((out/logfile).open('w'))
                proc = subprocess.Popen(args, env=env, cwd=ROOT/'backend', stdout=log, stderr=subprocess.STDOUT)
                stack.callback(stop, proc)
                return proc

            worker = launch([sys.executable, __file__, '--worker', str(worker_port), str(config), str(provider.server_port)], 'worker.log')
            ready(worker_url+'/health', worker)
            command = ['java', '-jar', str(jar)]
            backend = launch(command, 'backend-before.log')
            ready(base+'/health', backend)
            tokens = {}
            def call(method, path, role=None, expected=200, **kwargs):
                headers = {'Authorization': 'Bearer '+tokens[role]} if role else {}
                t = time.monotonic()
                response = requests.request(method, base+path, headers=headers, timeout=30, **kwargs)
                record['requests'].append({'method':method, 'path':path, 'role':role or 'anonymous',
                                           'status':response.status_code,'id':response.headers.get('X-Request-ID'),
                                           'elapsedSeconds':round(time.monotonic()-t, 4)})
                if response.status_code != expected:
                    raise AssertionError(f'{method} {path} returned {response.status_code}, expected {expected}')
                return response.json() if response.content else None
            for role in ('driver', 'reviewer', 'researcher'):
                tokens[role] = call('POST', '/auth/login', json={'username':role,'password':'12345'})['token']
            from release_fixture import publish
            record['release']=publish(base,'yolo-llm','yolov8n-sha256:'+hashlib.sha256((ROOT/'worker/models/yolov8n.pt').read_bytes()).hexdigest())
            vehicle = call('GET','/vehicles','driver')[0]
            image_path = out/'black.png'
            captured_at = now()
            cv2.imwrite(str(image_path),np.zeros((240,320,3),np.uint8))
            image = image_path.read_bytes()
            digest = hashlib.sha256(image).hexdigest()
            metadata = {'vehicleId': vehicle['id'], 'capturedAt': captured_at, 'sourceId': 'synthetic:all-zero-rgb'}
            asset = call('POST','/assets/upload','driver',params=metadata,
                         files={'file':('black.png',image,'image/png')})
            check('authenticated_upload','driver, bound vehicle, all-zero 320x240 RGB PNG','asset linked to selected vehicle',
                  {'assetId':asset['id'],'vehicleId':asset['vehicleId'],'sha256':digest}, asset['vehicleId']==vehicle['id'])
            job = call('POST','/jobs','driver',json={'assetId':asset['id'],'modelKey':'yolo-llm'})
            jid = record['jobId'] = job['id']
            until = time.monotonic()+100
            while job['status'] not in ('COMPLETED','FAILED') and time.monotonic()<until:
                time.sleep(.3)
                job = call('GET',f'/jobs/{jid}','driver')
            check('worker_to_backend',jid,'COMPLETED',{'status':job['status'],'error':job['errorMessage']},job['status']=='COMPLETED')
            check('actual_provider_input','image in real adapter HTTP request','one black 240x320 input to fixture',
                  provider.calls,len(provider.calls)==1 and provider.calls[0]['shape']==[240,320,3] and provider.calls[0]['pixelMax']==0)
            save(out/'provider-response.json', {'model':'false-claim-fixture','choices':[{'message':{'content':RAW}}]})
            raw_job = call('GET',f'/jobs/{jid}','reviewer')
            result = json.loads(raw_job['resultJson'])
            llm = result['llm']
            save(out/'reviewer-original.json',result)
            check('retained_original', 'reviewer GET job','unverified exact raw response, matching input and no accepted answer',
                  {'verificationStatus':llm.get('verificationStatus'),'sameRaw':llm.get('rawResponse')==RAW,
                   'rawSummary':llm.get('rawAnswer',{}).get('summary'),'inputSha256':result.get('inputSha256'),
                   'detectionCounts':result.get('detectionCounts')},
                  llm.get('verificationStatus')=='UNVERIFIED' and llm.get('rawResponse')==RAW and llm.get('rawAnswer')==ANSWER
                  and 'answer' not in llm and result.get('inputSha256')==digest and not result['detections'])
            cases = [r for r in call('GET','/reviews','reviewer') if r['jobId']==jid]
            rid = record['reviewId'] = cases[0]['id'] if cases else None
            check('automatic_review',jid,'one OPEN LLM_REVIEW_REQUIRED case without a report submission',
                  [{'id':r['id'],'type':r['feedbackType'],'status':r['status']} for r in cases],
                  len(cases)==1 and cases[0]['feedbackType']=='LLM_REVIEW_REQUIRED' and cases[0]['status']=='OPEN')
            for role in ('driver','researcher'):
                job_result = json.loads(call('GET',f'/jobs/{jid}',role)['resultJson'])
                download = call('GET',f'/files/jobs/{jid}',role)
                related = call('GET',f'/reviews/{rid}/scene-jobs',role)
                views = [job_result,download]+[json.loads(j['resultJson']) for j in related]
                check(f'{role}_withheld',jid,'unverified status and no raw claim in job, file or related scene',
                      [{'verificationStatus':v['llm'].get('verificationStatus'),'llmKeys':sorted(v['llm'])} for v in views],
                      len(related)==1 and all(v['llm'].get('verificationStatus')=='UNVERIFIED' and FALSE not in json.dumps(v)
                                              and not {'answer','rawAnswer','rawResponse'}.intersection(v['llm']) for v in views))
            call('PUT',f'/reviews/{rid}/correction','driver',expected=403,json=CORRECTION)
            unchanged = next(r for r in call('GET','/reviews','reviewer') if r['id']==rid)
            check('driver_correction_denied',rid,'403 and correction remains empty',unchanged['correctedSummary'],unchanged['correctedSummary'] is None)
            corrected = call('PUT',f'/reviews/{rid}/correction','reviewer',json=CORRECTION)
            check('independent_correction',rid,'reviewer ID and independently stored UNKNOWN correction',
                  {'summary':corrected['correctedSummary'],'risk':corrected['correctedRiskLevel'],'reviewerId':corrected['reviewerId']},
                  corrected['correctedSummary']==CORRECTION['summary'] and corrected['correctedRiskLevel']=='UNKNOWN' and bool(corrected['reviewerId']))
            pid = backend.pid
            stop(backend)
            backend = launch(command, 'backend-after.log')
            ready(base+'/health',backend)
            after = json.loads(call('GET',f'/jobs/{jid}','reviewer')['resultJson'])
            restored = [r for r in call('GET','/reviews','reviewer') if r['jobId']==jid]
            save(out/'review-after-restart.json', restored)
            check('persistent_restart', {'job':jid,'review':rid,'priorPid':pid},'new JVM, same original and single identical saved review',
                  {'newPid':backend.pid,'sameOriginal':result==after,'sameCorrection':restored==[corrected]},
                  pid!=backend.pid and after==result and restored==[corrected])
            record['result']='PASS'
    except Exception as error:
        record['result']='FAIL'
        record['failure']=str(error)
        raise
    finally:
        record['endedUTC']=now()
        record['elapsedSeconds']=round(time.monotonic()-start,3)
        record['logs']=[name for name in ('worker.log','backend-before.log','backend-after.log') if (out/name).exists()]
        save(out/'steps.json',record)


if __name__ == '__main__':
    if sys.argv[1:2]==['--worker']:
        start_worker(*sys.argv[2:])
    else:
        parser=argparse.ArgumentParser(description=__doc__)
        parser.add_argument('--out', required=True, type=Path)
        parser.add_argument('--jar', type=Path, default=ROOT/'backend/target/drivescope-backend-0.1.0.jar')
        args=parser.parse_args()
        run(args.out.resolve(), args.jar.resolve())
        print(f'{TEST} PASS. See {args.out}/steps.json')
