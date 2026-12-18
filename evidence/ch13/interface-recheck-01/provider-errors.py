"""Inject only loopback provider transport responses, using the application adapter."""
import json,sys,tempfile,threading,time
from pathlib import Path
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
sys.path.insert(0,str(Path(sys.argv[1]).resolve()))
from worker import llm_adapter as llm
import cv2,numpy as np
cases=[('malformed',200,b'{'),('missing-field',200,b'{}'),('empty',200,b''),('server-error',503,b'private-provider-detail'),('timeout',200,b'')]
rows=[]
with tempfile.TemporaryDirectory() as td:
    image=Path(td)/'black.png';cv2.imwrite(str(image),np.zeros((32,32,3),np.uint8))
    llm.CONFIG_FILE=Path(td)/'config.json'
    for label,status,body in cases:
        calls=[]
        class Provider(BaseHTTPRequestHandler):
            def do_POST(self):
                self.rfile.read(int(self.headers['Content-Length']));calls.append(self.path)
                if label=='timeout':
                    time.sleep(47);return
                self.send_response(status);self.end_headers();self.wfile.write(body)
            def log_message(self,*args): pass
        with ThreadingHTTPServer(('127.0.0.1',0),Provider) as server:
            threading.Thread(target=server.serve_forever,daemon=True).start()
            llm.PROVIDERS['local']=('Loopback fixture','http://127.0.0.1:'+str(server.server_port))
            llm.save_config(dict(provider='local',model='classroom-fixture',enabled=True))
            start=time.monotonic();result=llm.analyze_scene(image,{})
            rows.append(dict(test=label,expected='FAILED after one provider request',actual=result,requests=len(calls),seconds=time.monotonic()-start))
            assert result['status']=='FAILED' and len(calls)==1 and 'private-provider-detail' not in str(result)
            server.shutdown()
            Path(sys.argv[2]).write_text(json.dumps(rows,indent=2)+'\n')
