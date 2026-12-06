"""Nominate, approve and publish through the real API under seeded classroom roles."""
import json
import urllib.request

def publish(api,pipeline,version):
    def post(path,body,token=None):
        headers={'Content-Type':'application/json'}
        if token: headers['Authorization']='Bearer '+token
        req=urllib.request.Request(api+path,data=json.dumps(body).encode(),headers=headers)
        with urllib.request.urlopen(req,timeout=15) as response:return json.load(response)
    def login(role):return post('/auth/login',{'username':role,'password':'12345'})['token']
    candidate=post('/releases',{'pipeline':pipeline,'modelVersion':version},login('researcher'))
    path='/releases/'+candidate['id']
    post(path+'/approve',{},login('reviewer'))
    return post(path+'/publish',{},login('admin'))
