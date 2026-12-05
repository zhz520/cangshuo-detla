"""Host-only handoff of a frozen, already prepared shared release. No worker privilege changes."""
import argparse
import datetime as dt
import hashlib
import json
import os
import re
import stat
import subprocess
import sys
from pathlib import Path

SHARED = Path('/www/delta/shared')
PILOT = Path('/opt/apps/520/releases')
STATE = Path('/var/lib/delta-shared/updater')
AUTH = ['docker', 'exec', '-i', 'cangshuo-detla-authority-authority-1', 'node', 'scripts/local-release.mjs']


def need(ok, reason):
    if not ok:
        raise ValueError(reason)


def safe(path, directory=False):
    s = path.lstat()
    need(path.resolve(strict=True) == path and s.st_uid == 0 and not s.st_mode & 0o022 and
         (stat.S_ISDIR(s.st_mode) if directory else stat.S_ISREG(s.st_mode)), 'unsafe release path')
    return path


def digest(data):
    return hashlib.sha256(data).hexdigest()


def run(cmd, data=None):
    p = subprocess.run(cmd, input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=300, check=False)
    need(p.returncode == 0, 'operation declined; inspect receipts before retry')
    return p.stdout


def identity(p, version, commit):
    need(p['head'] == commit and p['version'] == version and p['short'] == commit[:8], 'freeze mismatch')
    assets = []
    for c in ('backend', 'admin', 'h5'):
        a = p['assets'][c]
        need(a['name'] == 'cangshuo-'+c+'.zip' and p['inputs'][a['name']] == a['sha256'], 'asset mismatch')
        assets.append({k: a[k] for k in ('name','size','sha256')})
    assets.append(dict(name='release-manifest.json',size=p['manifestSize'],sha256=p['inputs']['release-manifest.json']))
    return assets


def main():
    import fcntl
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('mode', choices=['check','issue'])
    for k in ('version','commit','pins','from-version'):
        ap.add_argument('--'+k, required=True)
    a=ap.parse_args()
    need(os.geteuid()==0 and re.fullmatch(r'[a-f0-9]{64}',a.pins) and re.fullmatch(r'[a-f0-9]{40}',a.commit)
         and all(re.fullmatch(r'(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)',v) for v in (a.version,a.from_version)), 'invalid freeze')
    suffix=a.version+'-'+a.commit[:8]
    stage=safe(SHARED/('ops-retry-stage-'+suffix),True)
    pilot=safe(PILOT/('retry-stage-'+suffix),True)
    pins=safe(stage/'pins.json').read_bytes()
    need(digest(pins)==a.pins,'independently pinned digest required')
    p=json.loads(pins);assets=identity(p,a.version,a.commit)
    receipt=json.loads(safe(pilot/'520.confirmed.json').read_bytes())
    need(receipt['pins']==a.pins and receipt['commit']==a.commit and receipt['backupManifest']==digest(safe(pilot/'520.switch.json').read_bytes()),'missing pilot acceptance')
    iso=lambda v:dt.datetime.fromtimestamp(v,dt.timezone.utc).isoformat()
    req=dict(mode=a.mode,product='detla',group='delta-shared-prod',fromVersion=a.from_version,targetVersion=a.version,
             commit=a.commit,confirmedAt=iso(p['start']),endAt=iso(p['end']),assets=assets)
    if a.mode=='check':
        print(run(AUTH,json.dumps(req).encode()).decode().strip())
        return
    need(json.loads(safe(STATE/'current.json').read_bytes())['release']==a.from_version and a.from_version!=a.version,'current version mismatch')
    # Never execute an operator script until its files are bound to the independently approved manifest.
    for path in stage.iterdir():
        need(not path.is_dir() or path.name=='__pycache__','unexpected import directory')
        if path.suffix in ('.py','.pyc','.so','.pyd','.zip') and (path.suffix != '.zip' or path.name not in {'cangshuo-admin.zip','cangshuo-backend.zip','cangshuo-h5.zip'}):
            need(path.suffix=='.py' and digest(safe(path).read_bytes())==p['inputs'].get(path.name),'unapproved operator module')
    safe(stage/'host.py')
    # Fixed interpreter, only reviewed stage modules, never use a staged bytecode cache.
    host=['/usr/bin/python3','-I','-B','-X','pycache_prefix=/dev/null','-c',
          "import runpy,sys;from pathlib import Path;p=Path(sys.argv.pop(1));sys.path.append(str(p.parent));runpy.run_path(str(p),run_name='__main__')",str(stage/'host.py')]
    fd=os.open(stage,os.O_RDONLY|os.O_DIRECTORY)
    try:
        fcntl.flock(fd,fcntl.LOCK_EX|fcntl.LOCK_NB)
        pre=json.loads(run(host+['signing-preflight','--pins',a.pins]))
        need(pre['pins']==a.pins and set(pre['dbs'])=={'jax','742','747','751'} and pre['github']['commit']==a.commit,'preflight mismatch')
        envelope=run(AUTH,json.dumps(req).encode())
        need(0<len(envelope)<=65536 and json.loads(envelope)['format']=='cangshuo-shared-release-v1','bad CLI response')
        run(host+['worker-ingest','--pins',a.pins],envelope)
        print('Submitted to native worker. Check worker journal and five-tenant acceptance before retention.')
    finally:
        os.close(fd)


if __name__=='__main__':
    try: main()
    except (KeyError,OSError,ValueError,subprocess.SubprocessError) as e:
        sys.exit('Handoff stopped: '+type(e).__name__+'; inspect frozen receipts, do not reissue.')
