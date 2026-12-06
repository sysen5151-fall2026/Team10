#!/usr/bin/env python3
import json,time,urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import urlencode
ROOT=Path(__file__).resolve().parents[1]
BASE='http://127.0.0.1:8080/api'
def api(path,token='',data=None,raw=None,content_type='application/json'):
    headers={'Content-Type':content_type}
    if token:headers['Authorization']='Bearer '+token
    request=urllib.request.Request(BASE+path,data=raw if raw is not None else (json.dumps(data).encode() if data is not None else None),headers=headers)
    with urllib.request.urlopen(request,timeout=30) as response:
        body=response.read()
        if 'json' in response.headers.get('Content-Type',''):return json.loads(body)
        return body

def await_job(token,job):
    for _ in range(180):
        result=api('/jobs/'+job['id'],token)
        if result['status']=='FAILED':raise AssertionError(result['errorMessage'])
        if result['status']=='COMPLETED':return json.loads(result['resultJson'])
        time.sleep(1)
    raise AssertionError('Inference timed out')

assert api('/health')
admin=api('/auth/login',data={'username':'admin','password':'12345'})['token']
scenes=api('/datasets/scenes',admin);assert len(scenes)==10
frames=api('/datasets/scenes/'+scenes[0]['token']+'/frames',admin)
sample=api('/datasets/samples/'+frames[0]['token'],admin);assert len(sample['cameras'])==6
picture=api(sample['cameras'][0]['url'].removeprefix('/api'),admin);assert picture[:2]==b'\xff\xd8'
assets=api('/assets',admin);builtins=[a for a in assets if a['type']=='NUSCENES_SCENE'];assert len(builtins)==10
summary=await_job(admin,api('/jobs',admin,{'assetId':builtins[0]['id'],'modelKey':'dataset-ground-truth'}));assert summary['mode']=='dataset-ground-truth'
yolo=await_job(admin,api('/jobs',admin,{'assetId':builtins[0]['id'],'modelKey':'yolov8n'}));assert yolo['mode']=='yolo-inference' and yolo['detections']
driver=api('/auth/login',data={'username':'driver','password':'12345'})['token']
vehicles=api('/vehicles',driver);assert vehicles
boundary='DriveScopeBoundaryTest'
raw=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="nuscenes-live-test.jpg"\r\nContent-Type: image/jpeg\r\n\r\n'.encode()+picture+f'\r\n--{boundary}--\r\n'.encode())
camera=sample['cameras'][0]
captured_at=datetime(1970,1,1,tzinfo=timezone.utc)+timedelta(microseconds=camera['timestamp'])
metadata=urlencode({'temporary':'true','vehicleId':vehicles[0]['id'],
                    'capturedAt':captured_at.isoformat(),'sourceId':'nuscenes:'+camera['token']})
a=api('/assets/upload?'+metadata,driver,raw=raw,content_type='multipart/form-data; boundary='+boundary)
driver_result=await_job(driver,api('/jobs',driver,{'assetId':a['id'],'modelKey':'yolov8n'}));assert driver_result['mode']=='yolo-inference'
enterprise=api('/auth/login',data={'username':'enterprise','password':'12345'});assert enterprise['user']['role']=='ENTERPRISE_ADMIN'
report={'sceneCount':len(scenes),'keyFrames':sum(s['nbr_samples'] for s in scenes),'cameraCount':len(sample['cameras']),'annotationCountFirstFrame':len(sample['annotations']),'groundTruthFrames':summary['frameCount'],'yoloDetections':len(yolo['detections']),'yoloSeconds':yolo['elapsedSeconds'],'driverUploadSeconds':driver_result['elapsedSeconds'],'modelVersion':yolo['modelVersion'],'result':'PASS'}
(ROOT/'.runtime/smoke-result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
for token in [admin,driver,enterprise['token']]:api('/auth/logout',token,{})
print(json.dumps(report,ensure_ascii=False,indent=2))
