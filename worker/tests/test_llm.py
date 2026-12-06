import io,json,os,sys,tempfile,unittest
from pathlib import Path
from unittest.mock import patch
import urllib.error
import cv2
import numpy as np
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import llm_adapter as llm

RISK={'overallLevel':'LOW','overallReason':'No immediate conflict cue','directions':{key:{'level':'LOW','reasons':['No specific conflict cue']} for key in ['left','front','right','rear']}}
OBS=['Road surface is visible','The frame contains a forward view','Lighting is limited','No depth measurement is available','No continuous motion is observed','The image is synthetic test evidence']
DIR={key:['No specific object is supported','Insufficient evidence for a directional conflict'] for key in ['left','front','right','rear']}

class LlmTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.file=patch.object(llm,'CONFIG_FILE',Path(self.tmp.name)/'llm.json');self.file.start()
        self.env=patch.dict(os.environ,{},clear=True);self.env.start()
    def tearDown(self):
        self.file.stop();self.env.stop();self.tmp.cleanup()
    def test_secret_is_not_returned_and_provider_change_cannot_reuse_key(self):
        result=llm.save_config({'provider':'ark','model':'test-vision','apiKey':'test-key-not-real','enabled':True})
        self.assertTrue(result['ready']);self.assertNotIn('test-key-not-real',json.dumps(result))
        self.assertEqual(llm.CONFIG_FILE.stat().st_mode & 0o777,0o600)
        with self.assertRaises(ValueError):llm.save_config({'provider':'qwen','model':'other','enabled':True})
    def test_json_validation(self):
        value={'summary':'Road','observations':OBS,'concerns':['No supported concern'],'limitations':['Single frame'],'directions':DIR,'cutInConcerns':['Insufficient evidence'],'riskAssessment':RISK}
        self.assertEqual(llm.validate_output('```json\n'+json.dumps(value)+'\n```'),value)
        for invalid in ['not json','[]','{"summary":"x"}','{"summary":"x","observations":{},"concerns":[],"limitations":[]}']:
            with self.assertRaises(ValueError):llm.validate_output(invalid)
    def test_minimum_evidence_lists_are_required(self):
        base={'summary':'Road','observations':['x']*6,'concerns':['none'],'limitations':['single frame'],'directions':{'left':['x','y'],'front':['x','y'],'right':['x','y'],'rear':['x','y']},'cutInConcerns':['Insufficient evidence'],'riskAssessment':RISK}
        self.assertEqual(llm.validate_output(json.dumps(base))['summary'],'Road')
        for key in ['observations','concerns','limitations','cutInConcerns']:
            bad=dict(base); bad[key]=[]
            with self.assertRaises(ValueError): llm.validate_output(json.dumps(bad))
        for path in [('riskAssessment',), ('riskAssessment','overallLevel'), ('riskAssessment','overallReason'),
                     ('riskAssessment','directions','front'), ('riskAssessment','directions','front','reasons')]:
            bad = json.loads(json.dumps(base))
            parent = bad
            for name in path[:-1]:
                parent = parent[name]
            del parent[path[-1]]
            with self.subTest(missing=path), self.assertRaises(ValueError):
                llm.validate_output(json.dumps(bad))
    def test_unconfigured_never_calls_provider(self):
        with patch.object(llm.urllib.request,'urlopen') as call:
            self.assertEqual(llm.analyze_scene(Path('unused'),{})['status'],'NOT_CONFIGURED');call.assert_not_called()
    def test_ollama_needs_no_api_key(self):
        result=llm.save_config({'provider':'ollama','model':'gemma3:4b','enabled':True})
        self.assertTrue(result['ready']);self.assertFalse(result['hasApiKey'])
        self.assertEqual(result['baseUrl'],'http://127.0.0.1:11434/v1')
    def test_ollama_uses_native_json_mode(self):
        llm.save_config({'provider':'ollama','model':'gemma3:4b','enabled':True})
        image=Path(self.tmp.name)/'image.jpg';cv2.imwrite(str(image),np.zeros((64,64,3),np.uint8))
        answer={'summary':'Test response','observations':OBS,'concerns':['No supported concern'],'limitations':['Mock provider for unit tests'],'directions':DIR,'cutInConcerns':['Insufficient evidence'],'riskAssessment':RISK}
        captured={}
        def respond(request,timeout):
            captured['body']=json.loads(request.data)
            return io.BytesIO(json.dumps({'model':'gemma3:4b','message':{'content':json.dumps(answer)}}).encode())
        with patch.object(llm.urllib.request,'urlopen',side_effect=respond):
            result=llm.analyze_scene(image,{'detectionCounts':{}})
        self.assertEqual(result['status'],'COMPLETED')
        self.assertEqual(captured['body']['format'],'json')
        self.assertEqual(captured['body']['options']['temperature'],0.0)
    def test_schema_valid_false_claim_requires_independent_review(self):
        llm.save_config({'provider':'ollama','model':'fixture','enabled':True})
        image = Path(self.tmp.name) / 'black.png'
        cv2.imwrite(str(image), np.zeros((64,64,3), np.uint8))
        answer = {'summary':'A red car is visible.', 'observations':OBS, 'concerns':['Red car'],
                  'limitations':['Single frame'], 'directions':DIR, 'cutInConcerns':['Insufficient evidence'],
                  'riskAssessment':RISK}
        raw = json.dumps(answer, indent=1)
        envelope = json.dumps({'model':'fixture', 'message':{'content':raw}}).encode()
        with patch.object(llm.urllib.request, 'urlopen', return_value=io.BytesIO(envelope)):
            result = llm.analyze_scene(image, {'detectionCounts':{}})
        self.assertEqual(result['status'], 'COMPLETED')
        self.assertEqual(result.get('verificationStatus'), 'UNVERIFIED')
        self.assertNotIn('answer', result)
        self.assertEqual(result['rawResponse'], raw)
        self.assertEqual(result['rawAnswer'], answer)

    def test_provider_success_and_safe_failure(self):
        llm.save_config({'provider':'ark','model':'test-vision','apiKey':'test-key-not-real','enabled':True})
        image=Path(self.tmp.name)/'image.jpg';cv2.imwrite(str(image),np.zeros((64,64,3),np.uint8))
        answer={'summary':'Test response','observations':OBS,'concerns':['No supported concern'],'limitations':['Mock provider for unit tests'],'directions':DIR,'cutInConcerns':['Insufficient evidence'],'riskAssessment':RISK}
        body=json.dumps({'choices':[{'message':{'content':json.dumps(answer)}}]}).encode()
        with patch.object(llm.urllib.request,'urlopen',return_value=io.BytesIO(body)):
            result=llm.analyze_scene(image,{'detectionCounts':{}})
            self.assertEqual(result['status'],'COMPLETED');self.assertEqual(result['rawAnswer'],answer)
        with patch.object(llm.urllib.request,'urlopen',side_effect=urllib.error.HTTPError('https://test',401,'Unauthorized',{},None)):
            result=llm.analyze_scene(image,{})
            self.assertEqual(result['status'],'FAILED');self.assertNotIn('test-key-not-real',json.dumps(result))
    def test_openai_responses_vision_request(self):
        llm.save_config({'provider':'openai','model':'test-openai-vision','apiKey':'test-key-not-real','enabled':True})
        image=Path(self.tmp.name)/'image.jpg';cv2.imwrite(str(image),np.zeros((64,64,3),np.uint8))
        answer={'summary':'Dark image','observations':OBS,'concerns':['No supported concern'],'limitations':['Synthetic test image'],'directions':DIR,'cutInConcerns':['Insufficient evidence'],'riskAssessment':RISK}
        envelope={'model':'test-openai-vision','output':[{'type':'message','content':[{'type':'output_text','text':json.dumps(answer)}]}]}
        captured={}
        def respond(request,timeout):
            captured['url']=request.full_url;captured['body']=json.loads(request.data);captured['auth']=request.headers['Authorization']
            return io.BytesIO(json.dumps(envelope).encode())
        with patch.object(llm.urllib.request,'urlopen',side_effect=respond):
            result=llm.analyze_scene(image,{'detectionCounts':{}})
        self.assertEqual(result['status'],'COMPLETED');self.assertEqual(result['rawAnswer'],answer)
        self.assertEqual(captured['url'],'https://api.openai.com/v1/responses')
        image_part=captured['body']['input'][0]['content'][2]
        self.assertEqual(image_part['type'],'input_image')
        self.assertTrue(image_part['image_url'].startswith('data:image/jpeg;base64,'))
        self.assertEqual(captured['auth'],'Bearer test-key-not-real')

if __name__=='__main__':unittest.main()
