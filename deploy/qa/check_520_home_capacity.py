"""Offline Docker gate for the opt-in 520 H5 image; never opens a host port or reads tenant data."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import uuid

CLIENT = r"""
import concurrent.futures, http.client, json, sys, time
def read(path='/', credentials=False):
    conn=http.client.HTTPConnection('127.0.0.1',80,timeout=3)
    try:
        headers={'Host':'kk.idcgov.cn'}
        if credentials: headers['Cookie']='qa=private'
        conn.request('GET',path,headers=headers); r=conn.getresponse(); data=r.read(1024*1024)
        if path=='/__delta_home_status':return r.status
        if r.status!=200:return 'HTTP '+str(r.status)
        if b'id="delta-home-markup"' in data and b'id="delta-home-state"' in data and b'QA product 01' in data:return 'ssr'
        if b'id="boot-pending"' in data and b'id="delta-home-state"' not in data:return 'shell'
        return 'invalid'
    except (OSError,http.client.HTTPException):return 'io-error'
    finally:conn.close()
for _ in range(60):
    if read('/__delta_home_status')==204:break
    time.sleep(.1)
from collections import Counter
def group(n,concurrency):
    with concurrent.futures.ThreadPoolExecutor(max_workers=concurrency) as pool:
        return dict(Counter(pool.map(lambda _:read(),range(n))))
print(json.dumps({'cold':read(),'serial':group(16,1),'burst':group(160,4),
                  'cookie':read(credentials=True),'query':read('/?from=qa'),'ready':read('/__delta_home_status')}))
"""

def check(image, out, repeats, legacy):
    endpoint = 'npipe:////./pipe/dockerDesktopLinuxEngine' if os.name == 'nt' else 'unix:///var/run/docker.sock'
    def docker(*args, stdin=None, timeout=120):
        r=subprocess.run(['docker','--host',endpoint,*args],input=stdin,text=True,encoding='utf8',
                         capture_output=True,timeout=timeout)
        if r.returncode:
            raise RuntimeError(f'local Docker {args[0]} failed: {r.stderr[:450]}')
        return r.stdout.strip()
    def iid(ref):
        value=docker('image','inspect','--format','{{.Id}}',ref)
        if not re.fullmatch('sha256:[a-f0-9]{64}',value):raise ValueError('expected local image ID')
        return value
    image=iid(image)
    client=iid('python:3.13-alpine')  # Local image only. Separate cgroup: load generation is not service memory.
    evidence={'image':image,'probe':client,'memoryMiB':48,'cpus':1,'legacyWorkers':legacy,'rows':[]}
    label='delta.qa.520-capacity'; owner=uuid.uuid4().hex
    for attempt in range(repeats):
        for gated in (True,False):
            row={'attempt':attempt+1,'requiresAgeConfirmation':gated,'pass':False}
            evidence['rows'].append(row)
            cid=docker('create','--pull=never','--network=none','--label',f'{label}={owner}',
                       '--memory=48m','--memory-swap=48m','--cpus=1','--pids-limit=100',image)
            if not re.fullmatch('[a-f0-9]{64}',cid):raise ValueError('unexpected container ID')
            def owned():
                if docker('inspect','--format','{{index .Config.Labels "'+label+'"}}',cid)!=owner:
                    raise RuntimeError('QA container identity changed')
            try:
                owned()
                with tempfile.TemporaryDirectory(prefix='home520-') as work:
                    site={'age_confirmation_enabled':'true' if gated else 'false'}
                    bootstrap={'site':site,'banners':[],'categories':[{'id':1,'name':'Category'}],
                               'products':[{'id':i,'name':f'QA product {i:02d}','price':'12.34','subtitle':'x'*100}
                                           for i in range(1,21)]}
                    loc=''
                    for uri,name,data in (('/api/system/config/site','policy',site),('/api/public/bootstrap','catalog',bootstrap)):
                        f=Path(work)/(name+'.json'); f.write_text(json.dumps({'code':200,'data':data}),encoding='utf8')
                        docker('cp',str(f),cid+':/tmp/'+f.name)
                        loc+='    location = '+uri+' { default_type application/json; alias /tmp/'+f.name+'; }\n'
                    f=Path(work)/'site.conf'; target=cid+':/etc/nginx/conf.d/default.conf'
                    docker('cp',target,str(f))
                    src=f.read_text(encoding='utf8'); anchor='    location ^~ /api/'
                    if src.count(anchor)!=1:raise ValueError('expected existing image site')
                    f.write_text(src.replace(anchor,loc+anchor),encoding='utf8',newline='\n');docker('cp',str(f),target)
                    if legacy:  # Historical control only. Never inject an improvement into the candidate.
                        f=Path(work)/'nginx.conf'; target=cid+':/etc/nginx/nginx.conf'; docker('cp',target,str(f))
                        src,n=re.subn(r'worker_processes\s+auto;',f'worker_processes {legacy};',f.read_text(encoding='utf8'))
                        if n!=1:raise ValueError('historical image does not use auto workers')
                        f.write_text(src,encoding='utf8',newline='\n');docker('cp',str(f),target)
                docker('start',cid)
                row['responses']=p=json.loads(docker('run','--rm','--pull=never','--network=container:'+cid,
                                                    '--cap-drop=ALL','--security-opt=no-new-privileges','-i',
                                                    '--entrypoint','python',client,'-I','-',stdin=CLIENT))
                row['health']=docker('exec',cid,'sh','-c','/usr/local/bin/delta-home-health >/dev/null 2>&1; echo $?')
                row['peakBytes']=int(docker('exec',cid,'cat','/sys/fs/cgroup/memory.peak'))
                events=dict(x.split() for x in docker('exec',cid,'cat','/sys/fs/cgroup/memory.events').splitlines())
                row['oomKills']=int(events['oom_kill'])
                key='shell' if gated else 'ssr'
                row['pass']=(p['ready']==204 and p['cookie']==p['query']=='shell'
                    and p['cold']==key and p['serial']=={key:16}
                    and sum(p['burst'].values())==160 and set(p['burst'])<=({'shell'} if gated else {'shell','ssr'})
                    and p['burst'].get(key,0)>=144 and row['health']=='0' and row['oomKills']==0)
            finally:
                owned();docker('rm','-fv',cid)
                out.write_text(json.dumps(evidence,indent=2)+'\n',encoding='utf8')
    return all(row['pass'] for row in evidence['rows'])

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--image',required=True,help='local immutable sha256 image ID')
    parser.add_argument('--out',required=True,type=Path,help='new file in an existing evidence directory')
    parser.add_argument('--repeats',type=int,choices=range(1,11),default=3)
    parser.add_argument('--legacy-workers',type=int,choices=[8],help='old candidate control, never a fix')
    args=parser.parse_args()
    if args.out.exists() or not re.fullmatch('sha256:[a-f0-9]{64}',args.image):parser.error('new output and immutable image required')
    raise SystemExit(0 if check(args.image,args.out,args.repeats,args.legacy_workers) else 1)
