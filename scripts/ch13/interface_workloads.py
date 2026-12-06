"""Small, sequential workloads for the Chapter 13 interface check."""
import hashlib
import json
import time
from datetime import datetime, timezone
from pathlib import Path

import cv2
import numpy as np


def serial_image_campaign(call, vehicle_id, version, out):
    candidate = call('POST', '/releases', 'researcher', json={'pipeline':'yolov8n','modelVersion':version})
    route = '/releases/' + candidate['id']
    call('POST', route+'/approve', 'reviewer')
    call('POST', route+'/publish', 'admin')
    rng = np.random.default_rng(515115)
    rows = []
    for number in range(30):
        pixels = rng.integers(0,256,(240,320,3),dtype=np.uint8)
        encoded, data = cv2.imencode('.png',pixels)
        assert encoded
        payload = data.tobytes()
        start = time.monotonic()
        metadata = {'vehicleId': vehicle_id, 'capturedAt': datetime.now(timezone.utc).isoformat(),
                    'sourceId': f'synthetic:seed-515115:episode-{number}'}
        asset = call('POST','/assets/upload','driver',params=metadata,
                     files={'file':(f'episode-{number}.png',payload,'image/png')})
        job = call('POST','/jobs','driver',json={'assetId':asset['id'],'modelKey':'yolov8n'})
        while job['status'] not in ('COMPLETED','FAILED') and time.monotonic()-start<65:
            time.sleep(.1)
            job = call('GET','/jobs/'+job['id'],'driver')
        assert job['status']=='COMPLETED', job
        result = call('GET','/files/jobs/'+job['id'],'reviewer')
        seconds=time.monotonic()-start
        digest=hashlib.sha256(payload).hexdigest()
        assert result['processedFrames']==1 and result['inputSha256']==digest
        rows.append(dict(episode=number+1,sha256=digest,bytes=len(payload),jobId=job['id'],
                         seconds=seconds,status=job['status'],within60=seconds<=60))
        (Path(out)/'image-episodes.json').write_text(json.dumps(rows,indent=2)+'\n')
    assert all(r['within60'] for r in rows)
    times=[r['seconds'] for r in rows]
    return dict(seed=515115,n=30,width=320,height=240,median=float(np.median(times)),
                p95=float(np.percentile(times,95)),maximum=max(times),lower95=.05**(1/30))
