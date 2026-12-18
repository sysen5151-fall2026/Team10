"""Exercise disabled-provider settings in an isolated project copy. No hosted model calls."""
import argparse, json, os, secrets, shutil, subprocess, sys, tempfile, time
from contextlib import ExitStack
from pathlib import Path
import requests

parser=argparse.ArgumentParser()
parser.add_argument('source',type=Path)
parser.add_argument('output',type=Path)
args=parser.parse_args()
root,out=args.source.resolve(),args.output.resolve()
out.mkdir(parents=True,exist_ok=False)
sys.path.insert(0,str(root/'scripts/ch13'))
from live_demo import Browser
from test_false_answer_workflow import ready, port, stop, now
record=dict(test='IF09-role-action-matrix',started=now(),requests=[])
marker=secrets.token_hex(18)
try:
 with tempfile.TemporaryDirectory() as td, ExitStack() as stack:
    work=Path(td)
    script=work/'worker'
    script.mkdir()
    for name in ('server.py','llm_adapter.py'):
        shutil.copyfile(root/'worker'/name,script/name)
    wp,bp,vp,cp=[port() for _ in range(4)]
    origin=lambda p:'http://127.0.0.1:'+str(p)
    env={k:v for k,v in os.environ.items() if not k.startswith(('DRIVESCOPE_LLM_','NVIDIA_','OPENAI_','DASHSCOPE_','ARK_'))}
    env.update(DRIVESCOPE_YOLO_WEIGHTS=str(root/'worker/models/yolov8n.pt'),DRIVESCOPE_WORKER_TOKEN=secrets.token_hex(20),DRIVESCOPE_WORKER_PORT=str(wp),DRIVESCOPE_WORKER_URL=origin(wp),DRIVESCOPE_API_URL=origin(bp),DRIVESCOPE_STORAGE_ROOT=str(work/'store'),SERVER_PORT=str(bp),SPRING_DATASOURCE_URL='jdbc:h2:file:'+str(work/'database'))
    def launch(name,cmd,cwd,url=None):
        stream=stack.enter_context((out/(name+'.log')).open('w'))
        proc=subprocess.Popen(cmd,cwd=cwd,env=env,stdout=stream,stderr=subprocess.STDOUT)
        stack.callback(stop,proc)
        if url: ready(url,proc)
        return proc
    worker=launch('worker',[sys.executable,str(script/'server.py')],work,origin(wp)+'/health')
    launch('backend',['java','-jar',str(root/'backend/target/drivescope-backend-0.1.0.jar')],work,origin(bp)+'/api/health')
    api=origin(bp)+'/api'
    roles=('driver','enterprise','researcher','reviewer','admin')
    tokens={role:requests.post(api+'/auth/login',json=dict(username=role,password='12345'),timeout=8).json()['token'] for role in roles}
    import hashlib
    version='yolov8n-sha256:'+hashlib.sha256((root/'worker/models/yolov8n.pt').read_bytes()).hexdigest()
    def invoke(role,method,path,expected,scope,**kwargs):
        response=requests.request(method,api+path,headers={'Authorization':'Bearer '+tokens[role]},timeout=12,**kwargs)
        record['requests'].append(dict(role=role,method=method,path=path,scope=scope,expected=expected,status=response.status_code,requestId=response.headers.get('X-Request-ID')))
        assert response.status_code==expected,(role,path,expected,response.status_code,response.text[:120])
        return response
    vehicle=invoke('driver','GET','/vehicles',200,'bound vehicle').json()[0]
    asset=invoke('driver','POST','/assets/upload',200,'own asset',params={'vehicleId':vehicle['id']},files={'file':('test.png',(root/'verification/dashboard-result.png').read_bytes(),'image/png')}).json()
    def controlled(method,path,allowed,body,scope):
        for role in roles:
            if role!=allowed:invoke(role,method,path,403,scope,json=body)
        return invoke(allowed,method,path,200,scope,json=body)
    candidate=controlled('POST','/releases','researcher',dict(pipeline='yolov8n',modelVersion=version),'new candidate').json()
    route='/releases/'+candidate['id']
    controlled('POST',route+'/approve','reviewer',{},'pending candidate')
    controlled('POST',route+'/publish','admin',{},'approved candidate')
    config=dict(provider='ollama',model='gemma3:4b',apiKey='',enabled=False)
    controlled('PUT','/llm/config','admin',config,'platform policy')
    payload=dict(assetId=asset['id'],modelKey='yolov8n')
    def finish(job):
        deadline=time.monotonic()+30
        while job['status'] not in ('COMPLETED','FAILED') and time.monotonic()<deadline:
            job=invoke('reviewer','GET','/jobs/'+job['id'],200,'global review').json();time.sleep(.15)
        assert job['status']=='COMPLETED'
        return job['id']
    job=finish(invoke('driver','POST','/jobs',200,'own asset',json=payload).json())
    for staff in ('enterprise','researcher','reviewer','admin'):
        finish(invoke(staff,'POST','/jobs',200,'readable same-organization asset',json=payload).json())
    for role in roles:
        invoke(role,'GET','/assets/'+asset['id']+'/content',200,'own or same organization')
        invoke(role,'GET','/files/jobs/'+job,200,'own or same organization')
    experiment=finish(controlled('POST','/experiments','researcher',payload,'own experiment').json())
    route='/experiments/'+experiment
    for role in roles:invoke(role,'GET',route,200 if role=='researcher' else 403,'researcher-owned experiment')
    finish(controlled('POST',route+'/replay','researcher',{},'matching experiment').json())
    review=controlled('POST','/reviews','driver',dict(jobId=job,reason='Role matrix feedback'),'own job').json()
    route='/reviews/'+review['id']
    controlled('POST',route+'/decision','reviewer',dict(status='CONFIRMED',resolution='Independent inspection'),'open case')
    notice=controlled('POST',route+'/notices','reviewer',dict(content='Fixture advisory',scope='MODEL',risk='HIGH'),'confirmed case').json()
    nr='/reviews/notices/'+notice['id']
    controlled('POST',nr+'/submit','reviewer',{},'draft')
    controlled('POST',nr+'/approve','enterprise',dict(approve=True,reason='Matrix decision'),'same organization, pending revision')
    controlled('POST',nr+'/publish','enterprise',{},'approved revision')
    controlled('POST',route+'/decision','reviewer',dict(status='CLOSED',resolution='Evidence checked'),'confirmed case')
    route='/assets/'+asset['id']+'/disposition/'
    for action in ('ARCHIVE','EXPORT','DELETE'):
        controlled('POST',route+action,'admin',dict(reason='Disposable matrix fixture'),'governed inactive, review closed')
    record.update(result='PASS',jobId=job,reviewId=review['id'])
except Exception as exc:
 record.update(result='FAIL',error=str(exc).replace(marker,'[redacted]'));raise
finally:
 record['ended']=now();(out/'result.json').write_text(json.dumps(record,indent=2)+'\n')
