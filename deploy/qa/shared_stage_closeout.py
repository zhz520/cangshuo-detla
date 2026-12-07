"""Host-only post-retention closeout. No discovery-by-age, arbitrary roots or recursive unlink."""
import argparse
import contextlib
import datetime as dt
import hashlib
import json
import os
import re
import stat
import subprocess
import sys
import time
from pathlib import Path

G = Path('/www/delta/shared')
W = Path('/var/lib/delta-shared/updater')
P = Path('/opt/apps/520')
B = W / 'release-preflight-backups'
GROUP = 'delta-shared-prod'
TEN = {'742', '747', '751', 'jax'}
FIVE = TEN | {'520'}
PART = ('backend', 'admin', 'h5')
UUID = r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}'
VER = r'(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}'
HEX = r'[0-9a-f]{64}'
SUFFIX = VER + r'-[0-9a-f]{8}'
SNAP = {'files.tar.gz'} | {t+'.sql.gz' for t in TEN}
NATIVE = {'customer-files.tar.gz'} | {'tenant-'+t+'.sql' for t in TEN}
PACK = {'candidate.jar','previous.jar','release-manifest.json','cloud-images.tar','image-layers.tar','image-pins.json'} | {'cangshuo-'+k+'.zip' for k in PART}
TOOLS = {'host.py','authority.py','io_ops.py','contracts.py','public_release.py','final_readonly.py',
         'financial_reconciliation.py','image_layer_transfer.py'}
RECORDS = {'shared.native.json','shared.ready.json','shared.started.json','shared.publish-intent.json',
           'signed-plan.json'} | {t+'.preflight.json' for t in TEN}
HOLD = re.compile(r'hold|preserv|legal|retain|keep[-_.]?forever|do.not.delete|保全|留置', re.I)


class Stop(ValueError):
    pass


def need(ok, reason):
    if not ok:
        raise Stop(reason)


def dig(b):
    return hashlib.sha256(b).hexdigest()


def canonical(x):
    return dig(json.dumps(x, sort_keys=True, separators=(',', ':')).encode())


def unique(pairs):
    obj = dict(pairs)
    need(len(obj) == len(pairs), 'duplicate JSON key')
    return obj


def parse(raw):
    return json.loads(raw, object_pairs_hook=unique)


def safe(p, directory=False):
    # Both fixed parents and the leaf must be root-controlled. Never follow aliases.
    for q in reversed((p,)+tuple(p.parents)):
        st = q.lstat()
        need(st.st_uid == 0 and not st.st_mode & 0o022 and
             (stat.S_ISDIR(st.st_mode) if q != p or directory else
              stat.S_ISREG(st.st_mode) and st.st_nlink == 1), 'unsafe path: '+str(p))
    return p


def stamp(p):
    s = p.lstat()
    return [s.st_dev,s.st_ino,s.st_mode,s.st_nlink,s.st_size,s.st_mtime_ns,s.st_ctime_ns]


def filehash(p):
    safe(p)
    before = stamp(p)
    h = hashlib.sha256()
    with p.open('rb') as f:
        for block in iter(lambda: f.read(1024*1024), b''):
            h.update(block)
    need(stamp(p) == before, 'file changed during hash')
    return h.hexdigest()


def doc(p, expected=None):
    raw = safe(p).read_bytes()
    if expected is not None:
        need(re.fullmatch(HEX, expected) and dig(raw) == expected, 'independent seal mismatch: '+p.name)
    return parse(raw)


def exact(d, names):
    return {p.name for p in safe(d, True).iterdir()} == set(names)


def sealed_backup(d, sums, names):
    need(set(sums) == names and exact(d, names | {'backup.json'}), 'backup inventory mismatch')
    need(all(filehash(d/n) == sums[n] for n in sorted(names)), 'backup fingerprint mismatch')


def run(*argv):
    return subprocess.check_output(argv, stderr=subprocess.DEVNULL, timeout=120).decode()


def related(a,b):
    return a == b or a in b.parents or b in a.parents


def mount_blocked(path, row, worker_id, worker_image):
    who, cid, image, kind, src, dst = row
    src = Path(src)
    if not related(src.resolve(),path) and not related(src,path):
        return False
    # Only two known self-bind ancestors on this exact running worker, never the target mount.
    return not (who == '/delta-shared-worker' and cid == worker_id and image == worker_image and
                kind == 'bind' and src == Path(dst) == src.resolve() and
                src in (G.parent,W.parent) and src in path.parents and (G in path.parents or B in path.parents))


def references(worker_image):
    ids = run('docker','ps','-aq','--no-trunc').split()
    wid = run('docker','inspect','-f','{{.Id}} {{.Image}} {{.State.Status}}','delta-shared-worker').split()
    need(len(wid)==3 and wid[0] in ids and wid[1:]==[worker_image,'running'], 'worker identity')
    fmt = '{{.Name}} {{.Id}} {{.Image}} {{json .Mounts}}|{{json (index .Config.Labels "com.docker.compose.project.config_files")}}'
    rows = run('docker','inspect','-f',fmt,*ids).splitlines()
    need(len(rows)==len(ids), 'incomplete container inventory')
    mounts, aliases, binds = [], set(), []
    for row in rows:
        head, label = row.rsplit('|',1)
        who,cid,image,text = head.split(' ',3)
        for m in json.loads(text):
            if m['Type'] in ('bind','volume'):
                need(Path(m['Source']).is_absolute(), 'unknown mount source')
                mounts.append((who,cid,image,m['Type'],m['Source'],m['Destination']))
            else:
                need(m['Type']=='tmpfs', 'unclassified mount')
        for name in (json.loads(label) or '').split(','):
            if name:
                need(Path(name).is_absolute(), 'ambiguous compose path')
                aliases.add(Path(name).resolve())
    unescape = lambda v: Path(re.sub(r'\\([0-7]{3})',lambda m:chr(int(m.group(1),8)),v))
    for ln in Path('/proc/self/mountinfo').read_text().splitlines():
        v=ln.split()
        binds.append((unescape(v[3]),unescape(v[4])))
    for parent in (P/'releases',P/'backups',G,G/'releases',W,W/'backups',B):
        for q in safe(parent,True).iterdir():
            if q.is_symlink():
                aliases.add(q.resolve(strict=True))
    def blocked(p):
        return (any(mount_blocked(p,r,wid[0],worker_image) for r in mounts) or any(related(p,q) for q in aliases)
                or any((root!=Path('/') and (related(root,p) or related(dest,p))) or
                       dest==p or p in dest.parents for root,dest in binds))
    return blocked


def busy(p):
    # No kill signal or lock acquisition. rc=1 with diagnostics is NOT a negative result.
    r=subprocess.run(['fuser',str(p)],stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=30)
    if r.returncode!=1 or r.stdout.strip() or r.stderr.strip():
        return True
    flags=run('lsattr','-d',str(p)).split()[0]
    if 'i' in flags or 'a' in flags or os.listxattr(str(p),follow_symlinks=False):
        return True
    s=p.lstat()
    key=(os.major(s.st_dev),os.minor(s.st_dev),s.st_ino)
    for dev1,dev2,ino in re.findall(r'\b([a-fA-F0-9]+):([a-fA-F0-9]+):(\d+)\b',Path('/proc/locks').read_text()):
        if (int(dev1,16),int(dev2,16),int(ino))==key:
            return True
    return False


def holds():
    pins,inos=set(),set()
    preserved=W/'preserved-backups'
    for d in (G,W,B,P,P/'releases'):
        need(not any(HOLD.search(f.name) for f in safe(d,True).iterdir() if f!=preserved), 'unclassified root hold')
    if os.path.lexists(str(preserved)):
        for folder in safe(preserved,True).iterdir():
            r=doc(safe(folder,True)/'receipt.json')
            need(set(r)=={'pins','files'} and re.fullmatch(HEX,r['pins']) and r['files'],'unclassified hold receipt')
            pins.add(r['pins'])
            for v in r['files']:
                need(set(v)=={'set','name','size','inode'} and type(v['inode']) is int,'unclassified hold')
                inos.add(v['inode'])
    return pins,inos


def idle(mine=None):
    need(run('systemctl','is-active','cangshuo-shared-worker.service').strip()=='active','worker not active')
    need(not any(os.path.lexists(str(W/n)) for n in ('journal.json','maintenance','maintenance.flag')) and
         all(exact(W/n,set()) for n in ('processing','inbox')), 'worker queue or recovery active')
    lock=W/'execute.lock'
    need((not os.path.lexists(str(lock))) if mine is None else
         (lock.lstat().st_dev,lock.lstat().st_ino)==mine, 'worker lock changed or busy')


@contextlib.contextmanager
def guards(apply):
    import fcntl
    with contextlib.ExitStack() as stack:
        for p in (P/'.520-deploy.lock',W/'.delta1390-ops.lock'):
            fd=os.open(str(safe(p)),os.O_RDONLY|os.O_NOFOLLOW)
            stack.callback(os.close,fd)
            fcntl.flock(fd,fcntl.LOCK_EX|fcntl.LOCK_NB)
        idle()
        mine=None
        if apply:
            p=W/'execute.lock'
            fd=os.open(str(p),os.O_CREAT|os.O_EXCL|os.O_WRONLY|os.O_NOFOLLOW,0o600)
            stack.callback(os.close,fd)
            s=os.fstat(fd); mine=(s.st_dev,s.st_ino)
            def unlock():
                need((p.lstat().st_dev,p.lstat().st_ino)==mine,'worker lock replaced')
                p.unlink()
            stack.callback(unlock)
        yield mine


def tree_build(root):
    # Same framing as deploy/qa/build_identity.py, but reject nonregular entries.
    safe(root,True); h=hashlib.sha256()
    for f in sorted(root.rglob('*'),key=lambda x:x.relative_to(root).as_posix()):
        if f.is_dir():
            safe(f,True);continue
        safe(f)
        n=f.relative_to(root).as_posix().encode()
        if n==b'cangshuo-version.json':
            continue
        before=stamp(f);h.update(len(n).to_bytes(8,'big')+n+before[4].to_bytes(8,'big'))
        with f.open('rb') as r:
            for block in iter(lambda:r.read(1024**2),b''):
                h.update(block)
        need(stamp(f)==before,'web build changed while verifying')
    return h.hexdigest()


def pilot_backup(pilot, suffix, head, pin, frozen):
    ack=doc(pilot/'520.confirmed.json')
    switch=pilot/'520.switch.json'
    need(doc(pilot/'pins.json',pin)==frozen and
         ack==dict(pins=pin,commit=head,backupManifest=filehash(switch)),'520 confirmation')
    ps=doc(switch,ack['backupManifest'])
    retry=P/'backups'/(suffix+'-retry')
    patch=P/'backups'/(suffix+'-patch')
    # Match the receipt bytes to a canonical, batch-specific path before opening it.
    need(ps['pins']==pin and ps['backup'] in (str(retry),str(patch)),'pilot snapshot path')
    pb=retry if ps['backup']==str(retry) else patch
    bm=doc(pb/'backup.json')
    expected=dict(pins=pin,sums=ps['sums'])
    if pb==patch:
        need(bm.get('schemaUnchanged') is True,'patch snapshot schema receipt')
        expected['schemaUnchanged']=True
    need(bm==expected,'pilot snapshot seal')
    sealed_backup(pb,ps['sums'],{'active.json','files.tar.gz','520.sql.gz'})
    return ps,pb


def batch(e):
    """Require the already accepted native cleanup; not a replacement or an alternative gate."""
    final,worker,browser,native=e['final'],e['worker'],e['browser'],e['native']
    h,pin=final['head'],final['pin']
    need(re.fullmatch('[a-f0-9]{40}',h) and re.fullmatch(HEX,pin),'invalid batch identity')
    cur=doc(W/'current.json');v=cur['release'];ident=cur['releaseId']
    need(re.fullmatch(UUID,ident) and re.fullmatch(VER,v) and cur['components']==dict.fromkeys(PART,v),'current state')
    receipt=doc(W/'retention'/(ident+'.json'));prior=receipt['previousRelease']
    need(re.fullmatch(UUID,prior) and prior!=ident and receipt['current']==ident,'no distinct rollback')
    live,back=(G/'releases'/i for i in (ident,prior))
    need((G/'current').is_symlink() and (G/'current').resolve(strict=True)==safe(live,True) and
         receipt['previousPath']==str(safe(back,True)),'pointer mismatch')
    suffix=v+'-'+h[:8];stage=G/('ops-retry-stage-'+suffix)
    p=doc(stage/'pins.json',pin); need((p['head'],p['version'])==(h,v),'wrong frozen stage')
    old=e['rollback'];ov=old['version'];oh=p['oldHead']
    need(re.fullmatch(VER,ov) and re.fullmatch('[a-f0-9]{40}',oh) and
         tuple(map(int,ov.split('.')))<tuple(map(int,v.split('.'))),'rollback version')
    oldstage=G/('ops-retry-stage-'+ov+'-'+oh[:8]);op=doc(oldstage/'pins.json',old['pins'])
    need((op['head'],op['version'],op['builds'],op['newIds'])==(oh,ov,p['oldBuilds'],p['oldIds']),'rollback lineage')
    for d,meta in ((live,p),(back,op)):
        need(filehash(d/'backend/delta-admin.jar')==meta['builds']['backend'],'rollback/runtime JAR')
        for k in ('h5','admin'):
            need(tree_build(d/k)==meta['builds'][k] and doc(d/k/'cangshuo-version.json')==dict(component=k,version=meta['version'],buildId=meta['builds'][k]),'web pointer')
    snap=W/'backups'/ident
    need(exact(snap,NATIVE) and set(receipt['backup'])==NATIVE and all(
        filehash(snap/n)==receipt['backup'][n]['sha256'] and (snap/n).stat().st_size==receipt['backup'][n]['size']
        for n in NATIVE),'retained worker snapshot')
    ready=doc(stage/'shared.ready.json');sb=B/suffix
    need(ready['pins']==pin and ready['previous']==str(back) and ready['backup']==str(sb) and
         doc(sb/'backup.json')==dict(pins=pin,previous=str(back),sums=ready['sums']),'current preflight receipt')
    sealed_backup(sb,ready['sums'],SNAP)
    pilot=P/'releases'/('retry-stage-'+suffix)
    ps,pb=pilot_backup(pilot,suffix,h,pin,p)
    core=['kk-520-demo-'+k for k in PART+('mysql','redis')]+['delta-shared-backend','delta-admin-ui','delta-h5','delta-shared-mysql','delta-shared-redis']
    need(run('docker','inspect','-f','{{.State.Health.Status}}',*core).split()==['healthy']*10,'live health mismatch')
    active=Path(ps['active'])
    need(P in active.parents and active.name=='active.compose.json' and filehash(active)==ps['new'],'520 active pointer')
    active_rows=doc(active)['services'];rollback_rows=doc(pb/'active.json')['services']
    for k in PART:
        tag='kk-520-'+k+':'+suffix;oldtag='kk-520-'+k+':'+ov+'-'+oh[:8]
        need(active_rows[k]['image']==tag and rollback_rows[k]['image']==oldtag and
             run('docker','inspect','-f','{{.Image}} {{.Config.Image}}','kk-520-demo-'+k).split()==[p['newIds'][k],tag]
             and run('docker','image','inspect','-f','{{.Id}}',oldtag).strip()==p['oldIds'][k],'520 runtime/rollback image mismatch')
    f=final['result'];ten=f['fixtureSourceTenants']
    need((f['commit'],f['pins'],f['version'],f['healthy'],f['readOnly'])==(h,pin,v,10,True) and
         f['finance']==dict.fromkeys(FIVE,12) and f['publicAndOriginBuilds']==dict.fromkeys(FIVE,3) and
         len(ten)==len(set(ten)) and set(ten) in (FIVE,FIVE-{'751'}) and f['ownFile200']==len(ten) and
         f['crossFile404']==8*len(ten) and f['missing751Controls404']==(0 if '751' in ten else 10),'final acceptance')
    need(worker['head']==h and worker['pin']==pin and worker['result']=={'id':ident,'status':'SUCCEEDED'} and
         p['start']<=worker['start']<=worker['end']<=final['start']<=final['end']<=time.time()<p['end'] and
         final['end']<=e['expires']<=p['end'] and time.time()<e['expires'],'wrong worker or expired acceptance')
    need(native['native']['keptReleaseId']==ident and native['native']['keptRollbackId']==prior and
         native['rollback']==ov and re.fullmatch(HEX,native['applied']),'existing retention not accepted')
    need(browser['head']==h and browser['readOnly'] is True and browser['engine'] and len(browser['results'])==5 and
         set(browser['results'])==set(browser['observations'])==FIVE,'browser evidence')
    for row in browser['observations'].values():
        need(row['builds']=={k:dict(version=v,buildId=p['builds'][k]) for k in PART} and
             [(x['site'],x['entry'],x['width']) for x in row['pages']]==[('h5','/',390),('admin','/',1440),('admin','/h5',390)],'browser batch')
        for page in row['pages']:
            when=dt.datetime.strptime(page['observedAt'],'%Y-%m-%dT%H:%M:%S.%fZ').replace(tzinfo=dt.timezone.utc).timestamp()
            need(final['start']-1<=when<=final['end']+1 and 200<=page['status']<300 and page['layout']['viewport']==page['width']
                 and 0<page['layout']['content']<=page['width']+1,'browser observation')
    audit={}
    with safe(W/'audit.jsonl').open(encoding='utf-8') as r:
        for line in r:
            row=parse(line)
            if row.get('releaseId'):
                audit[row['releaseId']]=row
    def success(i,version):
        row=audit[i]
        need(row['result']=='SUCCEEDED' and row['targetVersion']==version and row['serviceGroupId']==GROUP
             and len(row['tenants'])==4 and set(row['tenants'])==TEN,'audited identity')
        return row
    success(ident,v);prev=success(prior,ov)
    intent=doc(stage/'shared.publish-intent.json')
    need(intent['id']==ident and intent['pins']==pin and intent['sha256']==filehash(stage/'signed-plan.json'),'queue envelope seal')
    return p,{ident,prior},ov,prev,success


def qualified(name):
    return re.fullmatch('ops-(?:retry-)?stage-'+SUFFIX,name) or re.fullmatch(SUFFIX,name)


def historical_queue(stage,item,audit):
    """Native copies are exact bytes. Only the independent historical download may lack one LF."""
    ident=item['releaseId']
    need(re.fullmatch(UUID,ident) and audit['releaseId']==ident and audit['result']=='SUCCEEDED'
         and audit['serviceGroupId']==GROUP and audit['targetVersion']+'-'+item['head'][:8]==stage.name.split('stage-',1)[1]
         and len(audit['tenants'])==4 and set(audit['tenants'])==TEN,'historical queue audit identity')
    intent=doc(stage/'shared.publish-intent.json')
    need(intent['id']==ident and intent['pins']==item['pins'],'historical intent batch mismatch')
    directory=safe(W/'processed',True)
    copies=[p for p in directory.iterdir() if p.name==ident+'.json' or p.name.startswith(ident+'.json.')]
    need(len(copies)==1 and re.fullmatch(re.escape(ident)+r'\.json\.[0-9a-f]{8}',copies[0].name),
         'missing or ambiguous native processed envelope')
    def checked_bytes(path):
        safe(path);before=stamp(path)
        need(0<before[4]<=65536,'unexpected envelope size')
        with path.open('rb') as stream:
            raw=stream.read(65537)
        need(len(raw)==before[4] and stamp(path)==before,'envelope changed during read')
        return raw
    raw=checked_bytes(stage/'signed-plan.json')
    full=dig(raw)
    need(full==intent['sha256'] and checked_bytes(copies[0])==raw,'native envelope seal mismatch')
    q=item['priorSeal']['queueSha256']
    need(re.fullmatch(HEX,q) and (q==full or (raw.endswith(b'\n') and q==dig(raw[:-1]))),
         'archived queue seal mismatch')


def from_prior_receipt(d,item,meta,stage,audit):
    # Historical independent evidence: archived frozen pins, installed-plan digest,
    # sealed aggregate of ALL snapshot member hashes and the original inode/size/time index.
    h=item['priorSeal'];ready=doc(stage/'shared.ready.json')
    sf=stage.name.split('stage-',1)[1];snapshot=B/sf
    need(ready['previous']==str(G/'releases'/h['previousRelease']) and ready['pins']==item['pins'] and
         ready['backup']==str(snapshot) and set(ready['sums'])==SNAP and
         canonical(ready['sums'])==h['sumsSha256'] and set(h['snapshotMarks'])==SNAP|{'backup.json'},
         'independent old snapshot receipt mismatch')
    historical_queue(stage,item,audit)
    if d.parent==B:
        need(exact(d,SNAP|{'backup.json'}) and doc(d/'backup.json')==dict(pins=item['pins'],previous=ready['previous'],sums=ready['sums']),
             'historical backup/index mismatch')
        for n,mark in h['snapshotMarks'].items():
            st=safe(d/n).stat()
            need([st.st_dev,st.st_ino,st.st_mode,st.st_size,st.st_mtime_ns,st.st_ctime_ns]==mark,'old snapshot mark changed')
        return dict(ready['sums'],**{'backup.json':filehash(d/'backup.json')})
    names={x.name for x in safe(d,True).iterdir()}
    need(names <= set(meta['inputs'])|RECORDS|{'pins.json'} and RECORDS|{'pins.json'} <= names,'unexpected/missing stage evidence')
    need(doc(d/'shared.started.json')=={'pins':item['pins']},'old start marker')
    for t in TEN:
        need(doc(d/(t+'.preflight.json'))==dict(pins=item['pins'],db=ready['dbs'][t],dump=ready['sums'][t+'.sql.gz'],
             oldMismatches=0,newMismatches=0,finance=12),'old tenant preflight mismatch')
    # Live hashes ONLY for evidence that is to be retained/archived byte-for-byte,
    # never as independent authority to delete a business payload or backup.
    return {n:(filehash(d/n) if n in RECORDS else item['pins'] if n=='pins.json' else meta['inputs'][n]) for n in names}


def inspect_dir(d, item, ov, prev, success, protected, pins, inodes, blocked):
    # Independent archive index covers the EXACT immediate inventory, not caller-supplied paths to delete.
    shared=d.parent==G
    base=re.sub('^ops-(?:retry-)?stage-','',d.name)
    v,short=base.rsplit('-',1)
    need(tuple(map(int,v.split('.')))<tuple(map(int,ov.split('.'))) and item['releaseId'] not in protected,'protected version/ID')
    need(re.fullmatch(UUID,item['releaseId']) and re.fullmatch(HEX,item['pins']) and item['pins'] not in pins,'held release')
    row=success(item['releaseId'],v)
    need(tuple(map(int,row['targetVersion'].split('.')))<tuple(map(int,prev['targetVersion'].split('.'))) and row['at']<prev['at'] and item['head'][:8]==short and re.fullmatch('[a-f0-9]{40}',item['head']),'not an older audited batch')
    # Do not touch a stage (or its paired snapshot) whose sibling directory is unclassified.
    # Authenticate the head->release ID linkage using the worker-installed signed plan and ZIP hashes.
    plan=doc(W/'installed-plans'/item['releaseId'])
    need(plan['id']==item['releaseId'] and plan['targetVersion']==v and plan['serviceGroupId']==GROUP and
         len(plan['tenants'])==4 and set(plan['tenants'])==TEN,'installed plan mismatch')
    stage=G/item['stage']
    need(item['stage'] in ('ops-stage-'+base,'ops-retry-stage-'+base),'invalid stage binding')
    meta=doc(stage/'pins.json',item['pins'])
    need(meta['head']==item['head'] and meta['version']==v and len(plan['packages'])==3 and
         {q['component']:q['sha256'] for q in plan['packages']}=={k:meta['assets'][k]['sha256'] for k in PART},'old pins/plan mismatch')
    need(d.lstat().st_ino not in inodes,'directory under hold')
    intent=doc(stage/'shared.publish-intent.json')
    need(intent['id']==item['releaseId'] and intent['pins']==item['pins'] and
         intent['sha256']==filehash(stage/'signed-plan.json'),'historical queue envelope seal')
    names=from_prior_receipt(d,item,meta,stage,row) if 'priorSeal' in item else item['files']
    need(names and exact(d,names) and not blocked(d) and not busy(d),'directory inventory/protection/reference')
    if shared:
        need(stage==d and 'pins.json' in names and set(names)<=PACK|TOOLS|RECORDS|{'pins.json'},'unknown stage entry')
        preserve=set(names)&(RECORDS|{'pins.json'})
        removable=set(names)-preserve
        # Full stage removal is allowed ONLY when its immutable evidence survives independently.
        # No archive path is supplied by the caller. Never create/repair that archive here.
        if item.get('archivedReceipts') is True:
            archive=W/'stage-evidence'/item['releaseId']/d.name
            need(exact(archive,preserve) and all(filehash(archive/n)==names[n] for n in preserve),'independent receipt archive missing')
            # Keep the evidence-bearing stage while any corresponding preflight snapshot survives,
            # unless that snapshot also qualifies in this very plan (resolved after preview).
            removable=set(names)
        if item.get('archiveOnApply') is True:
            need(item.get('archivedReceipts') is not True,'ambiguous archive mode')
            archive=W/'stage-evidence'/item['releaseId']/d.name
            if os.path.lexists(str(archive)):
                need(exact(archive,preserve) and all(filehash(archive/n)==names[n] for n in preserve),'existing receipt archive mismatch')
            removable=set(names)
        for n in removable-preserve:
            need(meta['inputs'].get(n)==names[n],'unsealed stage payload')
    else:
        ready=doc(stage/'shared.ready.json',None if 'priorSeal' in item else item['readySha256']);m=doc(d/'backup.json')
        need(ready['pins']==item['pins'] and ready['backup']==str(d) and
             m==dict(pins=item['pins'],previous=ready['previous'],sums=ready['sums']) and
             set(names)==SNAP|{'backup.json'} and set(m['sums'])==SNAP and
             all(names[n]==m['sums'][n] for n in SNAP),'old preflight snapshot seal')
        removable=set(names)
    leaves={}
    for n,seal in sorted(names.items()):
        f=d/n
        need(re.fullmatch(HEX,seal) and safe(f).lstat().st_ino not in inodes and
             not busy(f) and not blocked(f) and filehash(f)==seal,'held, open, mounted or changed file')
        leaves[n]=stamp(f)
    return dict(dir=stamp(d),entries=leaves,seals=names,remove=sorted(removable),rmdir=(not shared or removable==set(names)))


def plan(e,mine=None):
    idle(mine)
    cfg=doc(G/'shared-worker.json')
    need(cfg.get('allow_execute') is True and cfg.get('service_group_id')==GROUP and cfg.get('repository')=='zhz520/cangshuo-detla' and
         cfg.get('root')==str(G) and cfg.get('state_dir')==str(W) and cfg.get('inbox_dir',str(W/'inbox'))==str(W/'inbox'),'worker configuration changed')
    need(e['format']=='delta-shared-closeout-v1' and e['group']==GROUP and
         e['review']['externalHoldsAndIndirectReferencesCleared'] is True and e['review']['ticket'].strip(),
         'external hold/reference review required')
    p,protected,ov,prev,success=batch(e)
    block=references(p['worker']['imageId'])
    held_pins,inodes=holds()
    index=e['objects'];need(all(qualified(n) for n in index),'invalid archive index')
    rows,skip={},{}
    for root in (G,B):
        for d in sorted(safe(root,True).iterdir()):
            if not qualified(d.name) or (d.name.startswith('ops-')!=(root==G)):
                continue
            if d.name not in index:
                skip[d.name]='unregistered';continue
            try:
                row=inspect_dir(d,index[d.name],ov,prev,success,protected,held_pins,inodes,block)
                if row['remove']:
                    rows[d.name]=row
                else:
                    skip[d.name]='no removable payload'
            except (Stop,KeyError,OSError,TypeError,ValueError) as ex:
                skip[d.name]=str(ex) if isinstance(ex,Stop) else 'unproven object'
    for n in list(rows):
        if n.startswith('ops-'):
            sf=re.sub('^ops-(?:retry-)?stage-','',n)
            variants=[G/(prefix+sf) for prefix in ('ops-stage-','ops-retry-stage-')]
            if sum(os.path.lexists(str(v)) for v in variants)!=1:
                skip[n]='ambiguous stage attempt';del rows[n]
    for n in list(rows):
        if not n.startswith('ops-'):
            st=index[n]['stage']
            if st not in rows and skip.get(st)!='no removable payload':
                skip[n]='paired stage not proven';del rows[n]
    for n in list(rows):
        if n.startswith('ops-') and rows[n]['rmdir']:
            suffix=re.sub('^ops-(?:retry-)?stage-','',n)
            if os.path.lexists(str(B/suffix)) and suffix not in rows:
                skip[n]='paired snapshot retained';del rows[n]
    return dict(binding=canonical(e),objects=rows,retained=skip)


def remove(d,row,seals,gate):
    # No recursive deletion. Anchor parent and child to verified directory descriptors.
    safe(d,True);flags=os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW
    remaining=set(row['entries'])
    need(stamp(d)==row['dir'],'directory changed before apply')
    for n in row['remove']+([None] if row['rmdir'] else []):
        # Probe before opening our own directory FD (otherwise fuser reports ourselves).
        gate(d,d/n if n else d)
        with contextlib.ExitStack() as stack:
            pfd=os.open(str(d.parent),flags);stack.callback(os.close,pfd)
            fd=os.open(d.name,flags,dir_fd=pfd);stack.callback(os.close,fd)
            st=os.fstat(fd)
            need([st.st_dev,st.st_ino]==row['dir'][:2] and set(os.listdir(fd))==remaining,'opened directory drift')
            if n is None:
                need(not remaining and stamp(d)[:2]==row['dir'][:2],'snapshot still populated or replaced')
                os.rmdir(d.name,dir_fd=pfd)
            else:
                need(stamp(d/n)==row['entries'][n] and filehash(d/n)==seals[n],'file changed before unlink')
                last=os.stat(n,dir_fd=fd,follow_symlinks=False)
                need([last.st_dev,last.st_ino,last.st_mode,last.st_nlink,last.st_size,last.st_mtime_ns,last.st_ctime_ns]==row['entries'][n],'opened directory entry replaced')
                os.unlink(n,dir_fd=fd);remaining.remove(n)


def archive_receipts(d,item,seals):
    # Explicit apply-only local preservation, fixed path, no replace; incomplete archive => STOP.
    if not item.get('archiveOnApply'):
        return
    archive=W/'stage-evidence'/item['releaseId']/d.name
    keep=set(seals)&(RECORDS|{'pins.json'})
    for parent in (archive.parent.parent,archive.parent):
        if not os.path.lexists(str(parent)):
            parent.mkdir(mode=0o700)
        safe(parent,True)
    if not os.path.lexists(str(archive)):
        archive.mkdir(mode=0o700)
        for n in sorted(keep):
            src=safe(d/n);need(src.stat().st_size<=4*1024**2,'oversized receipt')
            raw=src.read_bytes();need(dig(raw)==seals[n],'source receipt drift')
            fd=os.open(str(archive/n),os.O_WRONLY|os.O_NOFOLLOW|os.O_CREAT|os.O_EXCL,0o600)
            with os.fdopen(fd,'wb') as w:
                w.write(raw);w.flush();os.fsync(w.fileno())
        for parent in (archive,archive.parent,archive.parent.parent,W):
            fd=os.open(str(parent),os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
            try: os.fsync(fd)
            finally: os.close(fd)
    need(exact(archive,keep) and all(filehash(archive/n)==seals[n] for n in keep),'receipt preservation failed')


def execute(e,mode,reviewed=None):
    need(mode in ('preview','apply') and (reviewed is None if mode=='preview' else
         isinstance(reviewed,str) and re.fullmatch(HEX,reviewed)), 'apply requires reviewed SHA-256')
    with guards(mode=='apply') as mine:
        p=plan(e,mine); seal=canonical(p)
        if mode=='preview':
            return dict(sha256=seal,plan=p)
        need(reviewed==seal,'preview changed; nothing applied')
        def gate(d,path):
            idle(mine);need(time.time()<e['expires'],'window closed')
            pins,nodes=holds()
            need(not busy(d),'stage became busy')
            need(e['objects'][d.name]['pins'] not in pins and d.lstat().st_ino not in nodes and
                 path.lstat().st_ino not in nodes and not busy(path),'hold or open file appeared')
            need(not references(batch_worker)(path),'reference appeared')
            item=e['objects'][d.name]
            if d.parent==G and (item.get('archivedReceipts') or item.get('archiveOnApply')):
                seals=p['objects'][d.name]['seals'];keep=set(seals)&(RECORDS|{'pins.json'})
                archive=W/'stage-evidence'/item['releaseId']/d.name
                need(exact(archive,keep) and all(filehash(archive/n)==seals[n] for n in keep),'receipt archive drift')
        batch_worker=batch(e)[0]['worker']['imageId']
        for n,row in sorted(p['objects'].items()):
            if n.startswith('ops-'):
                archive_receipts(G/n,e['objects'][n],row['seals'])
        for n,row in sorted(p['objects'].items()):
            idle(mine)
            d=(G if n.startswith('ops-') else B)/n
            need(not busy(d) and not references(batch_worker)(d), 'directory became busy')
            remove(d,row,row['seals'],gate)
        idle(mine);batch(e)
        return dict(applied=seal,removedFiles=sum(len(x['remove']) for x in p['objects'].values()),
                    removedDirectories=sum(x['rmdir'] for x in p['objects'].values()),retained=p['retained'])


def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('mode',choices=('preview','apply'))
    ap.add_argument('--evidence-sha256',required=True);ap.add_argument('--reviewed-plan')
    a=ap.parse_args()
    need(os.geteuid()==0 and not sys.flags.optimize,'unoptimized root host process required')
    b=sys.stdin.buffer.read(8*1024**2+1)
    need(len(b)<=8*1024**2 and dig(b)==a.evidence_sha256,'independent evidence digest mismatch')
    print(json.dumps(execute(parse(b),a.mode,a.reviewed_plan),sort_keys=True))


if __name__=='__main__':
    try:
        main()
    except (OSError,ValueError,KeyError,TypeError,subprocess.SubprocessError) as ex:
        sys.exit('STOP: '+(str(ex) if isinstance(ex,Stop) else type(ex).__name__)+'; inspect before retry')
