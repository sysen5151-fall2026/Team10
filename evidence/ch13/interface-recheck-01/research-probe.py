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
record=dict(test='IF15-research-browser-poll',started=now(),requests=[])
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
    launch('vite',[str(root/'frontend/node_modules/.bin/vite'),'--host','127.0.0.1','--port',str(vp)],root/'frontend',origin(vp))
    launch('chrome',['/Applications/Google Chrome.app/Contents/MacOS/Google Chrome','--headless=new','--no-first-run','--disable-background-networking','--user-data-dir='+str(work/'browser'),'--remote-debugging-port='+str(cp),'about:blank'],work)
    browser=Browser(origin(cp),origin(vp));stack.callback(browser.ws.close)
    from release_fixture import publish
    import hashlib
    digest=hashlib.sha256((root/'worker/models/yolov8n.pt').read_bytes()).hexdigest()
    published=publish(origin(bp)+'/api','yolov8n','yolov8n-sha256:'+digest)
    browser.login('researcher')
    browser.nav('/app/research-lab','.experiment-setup')
    upload=browser.call('DOM.querySelector',dict(nodeId=browser.call('DOM.getDocument')['root']['nodeId'],selector='input[type=file]'))
    browser.call('DOM.setFileInputFiles',dict(nodeId=upload['nodeId'],files=[str(root/'verification/dashboard-result.png')]))
    browser.wait("document.querySelector('.file-picker').innerText.includes('dashboard-result')")
    browser.wait("Array.from(document.querySelectorAll('.pipeline-picker input')).some(i=>i.checked&&!i.disabled)")
    browser.call('Network.setBlockedURLs',dict(urls=['*/api/jobs/*']))
    browser.js("document.querySelector('.experiment-setup button.primary').click()")
    browser.wait("document.querySelector('[role=alert]')?.textContent.includes('Could not refresh job')")
    id_expression="Array.from(document.querySelectorAll('label')).find(l=>l.textContent.includes('Saved experiment ID')).querySelector('input').value"
    job_id=browser.js(id_expression)
    assert job_id and job_id in browser.js("document.querySelector('[role=alert]').textContent")
    browser.shot(out/'poll-error.png')
    browser.call('Network.setBlockedURLs',dict(urls=[]))
    deadline=time.monotonic()+20
    while time.monotonic()<deadline:
        snapshot=browser.api('experiments/'+job_id)
        if snapshot['job']['status']=='COMPLETED':break
        time.sleep(.25)
    assert snapshot['job']['status']=='COMPLETED'
    browser.js("Array.from(document.querySelectorAll('button')).find(b=>b.textContent==='Read snapshot').click()")
    browser.wait("Array.from(document.querySelectorAll('pre')).some(p=>p.textContent.includes('COMPLETED'))")
    browser.shot(out/'restored-snapshot.png')
    record.update(result='PASS',jobId=job_id,releaseId=published['id'],statusAfterRead=snapshot['job']['status'],browserRequests=browser.requests)
except Exception as exc:
 record.update(result='FAIL',error=str(exc).replace(marker,'[redacted]'));raise
finally:
 record['ended']=now();(out/'result.json').write_text(json.dumps(record,indent=2)+'\n')
