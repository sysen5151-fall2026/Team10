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
record=dict(test='IF11-provider-switch-browser',started=now(),requests=[])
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
    browser.nav('/login','.signin-submit')
    browser.js("document.querySelectorAll('.demo-role-grid button')[4].click();document.querySelector('.signin-submit').click()")
    browser.wait("!!localStorage.getItem('token')")
    browser.nav('/admin/llm','.llm-form')
    def cfg(provider,key,enabled,status):
        data=dict(provider=provider,model='acceptance-fixture',apiKey=key,enabled=enabled)
        response=browser.js("(async()=>{let r=await fetch('/api/llm/config',{method:'PUT',headers:{Authorization:'Bearer '+localStorage.getItem('token'),'Content-Type':'application/json'},body:JSON.stringify("+json.dumps(data)+")});return [r.status,await r.text()]})()")
        assert response[0]==status and marker not in response[1]
        record['requests'].append({'provider':provider,'enabled':enabled,'expected':status,'actual':response[0]})
        return json.loads(response[1])
    assert cfg('openai',marker,False,200)['hasApiKey']
    assert 'error' in cfg('qwen','',True,400)
    assert not cfg('qwen','',False,200)['hasApiKey']
    browser.nav('/admin/llm','.llm-form')
    browser.wait("document.querySelector('select').value==='qwen'")
    assert browser.js("document.querySelector('input[type=password]').value")=='' and marker not in browser.js('document.body.innerText')
    browser.shot(out/'settings.png')
    assert all(marker not in p.read_text(errors='replace') for p in out.glob('*.log'))
    stop(worker)
    res=browser.js("(async()=>{let r=await fetch('/api/llm/status',{headers:{Authorization:'Bearer '+localStorage.getItem('token')}});return [r.status,await r.json()]})()")
    assert res[0]==503 and res[1]['ready'] is False
    record.update(result='PASS',outage=res,secretInResponses=False,secretInDisplayedForm=False,secretInCapturedLogs=False,hostedInferenceCalls=0)
except Exception as exc:
 record.update(result='FAIL',error=str(exc).replace(marker,'[redacted]'));raise
finally:
 record['ended']=now();(out/'result.json').write_text(json.dumps(record,indent=2)+'\n')
