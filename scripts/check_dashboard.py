#!/usr/bin/env python3
"""Browser smoke checks using local Chrome's DevTools protocol (websocket-client)."""
import base64,json,subprocess,tempfile,time,urllib.request
from pathlib import Path
import websocket
ROOT=Path(__file__).resolve().parents[1]
profile=tempfile.mkdtemp(prefix='drivescope-chrome-')
chrome='/Applications/Google Chrome.app/Contents/MacOS/Google Chrome'
process=subprocess.Popen([chrome,'--headless=new','--disable-gpu','--no-proxy-server','--no-first-run','--no-default-browser-check','--remote-debugging-port=9223','--remote-allow-origins=http://localhost:9223','--user-data-dir='+profile,'--window-size=1440,1100','about:blank'],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
try:
    tabs=[]
    for _ in range(80):
        try:
            tabs=json.load(urllib.request.urlopen('http://127.0.0.1:9223/json',timeout=1));break
        except Exception:time.sleep(.25)
    ws=websocket.create_connection(next(tab for tab in tabs if tab.get('type')=='page')['webSocketDebuggerUrl'],origin='http://localhost:9223',timeout=30)
    counter=0;errors=[]
    def send(method,params=None):
        global counter
        counter+=1;target=counter;ws.send(json.dumps({'id':target,'method':method,'params':params or {}}))
        while True:
            response=json.loads(ws.recv())
            if response.get('method')=='Runtime.exceptionThrown':errors.append(response['params']['exceptionDetails'].get('text','JS exception'))
            if response.get('id')==target:
                if 'error' in response:raise RuntimeError(response['error'])
                return response.get('result',{})
    def js(code):
        result=send('Runtime.evaluate',{'expression':code,'awaitPromise':True,'returnByValue':True})
        if 'exceptionDetails' in result:raise AssertionError(result['exceptionDetails'])
        return result.get('result',{}).get('value')
    def navigate(path):
        response=send('Page.navigate',{'url':'http://127.0.0.1:5173'+path})
        assert not response.get('errorText'),response
        for _ in range(80):
            if js("location.origin==='http://127.0.0.1:5173' && !!document.querySelector('main')"):
                time.sleep(.5);return
            time.sleep(.25)
        raise AssertionError('Page did not mount: '+str(js('location.href')))
    send('Runtime.enable');send('Page.enable')
    navigate('/login')
    def login(user):
        data=js("(async()=>{const r=await fetch('/api/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({username:"+json.dumps(user)+",password:'12345'})});const data=await r.json();localStorage.setItem('token',data.token);return data.user.role})()")
        return data
    assert login('driver') == 'DRIVER'
    navigate('/app')
    for _ in range(40):
        if js("!!document.querySelector('.scene-image img')?.naturalWidth && document.querySelector('.vehicle-select select')?.value"):break
        time.sleep(.25)
    assert js("!!document.querySelector('.driver-dashboard')"), 'Driver dashboard must mount'
    assert js("document.querySelectorAll('.risk-level').length===3"), 'Three risk regions'
    assert js("document.documentElement.scrollWidth<=innerWidth"), 'Desktop overflow'
    shot=send('Page.captureScreenshot', {'format':'png'})
    (ROOT/'verification/dashboard-desktop.png').write_bytes(base64.b64decode(shot['data']))
    assert js("""(() => {
        const front = [...document.querySelectorAll('.six-camera-grid article')]
            .find(card => card.querySelector('b').textContent === 'CAM_FRONT');
        front.querySelector('button').click();
        return true;
    })()""")
    for _ in range(40):
        if js("!!document.querySelector('input[name=sourceId]')?.value"): break
        time.sleep(.25)
    assert js("!!document.querySelector('input[name=capturedAt]')?.value"), 'Dataset capture time is required'
    js("document.querySelector('.start-analysis').click()")
    for _ in range(100):
        if js("document.querySelectorAll('.recent-table tbody tr').length===1"):break
        if js("!!document.querySelector('.dashboard-error')"):raise AssertionError(js("document.querySelector('.dashboard-error').textContent"))
        time.sleep(.4)
    assert js("document.querySelectorAll('.recent-table tbody tr').length===1"), 'Upload must finish actual inference'
    assert js("!!document.querySelector('.scene-boxes rect')"), 'Detection boxes must be visible'
    js("document.querySelector('.text-button').click()")
    time.sleep(.3)
    shot=send('Page.captureScreenshot', {'format':'png'})
    (ROOT/'verification/dashboard-result.png').write_bytes(base64.b64decode(shot['data']))
    send('Emulation.setDeviceMetricsOverride', {'width':390,'height':844,'deviceScaleFactor':1,'mobile':True})
    time.sleep(.5)
    assert js("innerWidth === 390 && document.documentElement.scrollWidth<=innerWidth"), 'Mobile viewport or overflow'
    shot=send('Page.captureScreenshot', {'format':'png','captureBeyondViewport':True})
    (ROOT/'verification/dashboard-mobile.png').write_bytes(base64.b64decode(shot['data']))
    send('Emulation.clearDeviceMetricsOverride')
    navigate('/app/realtime')
    assert js("!!document.querySelector('.live-video')"), 'Realtime navigation works'
    navigate('/app/vehicles')
    assert js("!!document.querySelector('h1')"), 'Vehicles navigation works'
    assert not errors, errors
    print(json.dumps({'result':'PASS','checks':['desktop layout','three honest risk regions','actual image upload and YOLO inference','detection boxes','result revisit','390px mobile layout','realtime and vehicle navigation'],'uncaughtErrors':errors},ensure_ascii=False))
    ws.close()
finally:
    process.terminate()
    try: process.wait(timeout=10)
    except subprocess.TimeoutExpired: process.kill()
