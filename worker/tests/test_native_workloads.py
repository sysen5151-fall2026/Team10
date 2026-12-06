"""Executable workload sizes from project 814, VR14.3/5 and VR14.8."""
import io
import json
import random
import time
from unittest.mock import patch

from test_llm import DIR, OBS, RISK, cv2, llm, np, Path
import unittest
import server


class NativeWorkloads(unittest.TestCase):
    def test_vr14_8(self):
        rng = random.Random(515115)
        maximum = 0
        start = time.monotonic()
        for i in range(100):
            x, y, vx, vy = (rng.uniform(-20, 20) for _ in range(4))
            points = [dict(frame=t, center=[x+t*vx, y+t*vy]) for t in range(3)]
            tracks = {1: dict(label='car', points=points)}
            result = server.trajectory_summary(tracks, False)
            estimate = result['predictions'][0]
            self.assertEqual(estimate['method'], 'constant-image-velocity-v1')
            error = max(abs(estimate['projectedCenter'][k]-v) for k,v in enumerate((x+8*vx,y+8*vy)))
            maximum = max(maximum,error)
            self.assertLessEqual(error,.1)
            if i%4==0:
                points.pop()
            elif i%4==1:
                points[2]['frame']=20
            elif i%4==2:
                points[0]['frame']=-20
            unavailable=server.trajectory_summary(tracks,i%4==3)
            self.assertEqual(unavailable['status'],'INSUFFICIENT_EVIDENCE')
            self.assertFalse(unavailable['predictions'])
        print('VR14.8 positive=100 negative=100 maxAxisErrorPixels=',maximum,'seconds=',time.monotonic()-start)

    def test_vr14_3_and_5(self):
        import tempfile
        rng=random.Random(515114)
        start=time.monotonic()
        with tempfile.TemporaryDirectory() as directory, patch.object(llm,'CONFIG_FILE',Path(directory)/'config.json'):
            llm.save_config(dict(provider='ollama',model='fixture',enabled=True))
            image=Path(directory)/'black.png'
            cv2.imwrite(str(image),np.zeros((64,64,3),np.uint8))
            for _ in range(200):
                claim='There are %d %s vehicles.'%(rng.randint(1,8),rng.choice(['red','blue','white','green']))
                answer=dict(summary=claim,observations=OBS,concerns=[claim],limitations=['Single frame'],
                            directions=DIR,cutInConcerns=['Insufficient evidence'],riskAssessment=RISK)
                raw=json.dumps(answer)
                response=json.dumps(dict(model='fixture',message=dict(content=raw))).encode()
                with patch.object(llm.urllib.request,'urlopen',return_value=io.BytesIO(response)):
                    result=llm.analyze_scene(image,{'detectionCounts':{}})
                self.assertEqual(result['verificationStatus'],'UNVERIFIED')
                self.assertNotIn('answer',result)
                self.assertEqual(result['rawAnswer'],answer)
                self.assertEqual(result['rawResponse'],raw)
        print('VR14.3/5 adapter cases=200 escapes=0 oneSided95Upper=',1-.05**(1/200),'seconds=',time.monotonic()-start)
