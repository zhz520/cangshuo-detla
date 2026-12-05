"""Formal release finalizer: SSH root-deposited frozen release scope -> exact preview -> same-digest apply."""
import argparse
import hashlib
import json
import os
import re
import stat
import subprocess
import sys
import time
import types
import tempfile
from pathlib import Path

ENGINE = Path('/usr/local/sbin/delta-shared-stage-closeout')
ENGINE_SHA = '6f9f8e0063573b4e944de929a62bd50dd1924193dcfda88c833e266a28442249'
POLICY = Path('/etc/delta-shared/closeout')
GRANTS = POLICY / 'grants'
JOURNAL = Path('/var/lib/delta-shared/closeout-authorizations')
GROUP = 'delta-shared-prod'
FORMAT = 'delta-shared-closeout-apply-v1'
ID = r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}'
SHA = r'[a-f0-9]{64}'
VER = r'(?:0|[1-9]\d*)(?:\.(?:0|[1-9]\d*)){2}'
MAX = 8*1024*1024


def need(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def canonical(x):
    return digest(json.dumps(x, sort_keys=True, separators=(',', ':')).encode())


def parse(data):
    def unique(pairs):
        result = dict(pairs)
        need(len(result) == len(pairs), 'duplicate JSON key')
        return result
    def reject(_):
        raise ValueError('non-finite JSON')
    return json.loads(data.decode('utf-8'), object_pairs_hook=unique, parse_constant=reject)


def safe(path, directory=False):
    for p in reversed((path,) + tuple(path.parents)):
        st = p.lstat()
        need(st.st_uid == 0 and not st.st_mode & 0o022 and
             (stat.S_ISDIR(st.st_mode) if directory or p != path else
              stat.S_ISREG(st.st_mode) and st.st_nlink == 1), 'unsafe host path')


def read(path, limit):
    safe(path)
    with path.open('rb') as f:
        data = f.read(limit + 1)
    need(0 < len(data) <= limit, 'oversized or empty input')
    return data


def private(st, mode):
    kind=stat.S_ISDIR if mode==0o700 else stat.S_ISREG
    need(st.st_uid==0 and st.st_gid==0 and kind(st.st_mode) and stat.S_IMODE(st.st_mode)==mode
         and (mode==0o700 or st.st_nlink==1),'root ownership/private mode/link count required')


def grant_path(rid):
    need(match(ID,rid),'invalid release ID')
    safe(GRANTS,True);private(GRANTS.lstat(),0o700)
    return GRANTS/(rid+'.json')


def read_grant(rid):
    p=grant_path(rid)
    fd=os.open(str(p),os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
    with os.fdopen(fd,'rb') as f:
        st=os.fstat(fd);private(st,0o600);need(0<st.st_size<=MAX,'invalid deposit size')
        raw=f.read(MAX+1);end=os.fstat(fd);linked=p.lstat()
        mark=lambda v:(v.st_dev,v.st_ino,v.st_ctime_ns,v.st_size)
        need(mark(st)==mark(end)==mark(linked) and len(raw)==st.st_size,'deposit changed')
    return raw


def deposit(expected, raw, freeze_sha, gate_sha):
    # Validate before publishing. Linking a fully fsynced private temporary file never
    # replaces an existing deposit. The transient nlink=2 interval fails closed for readers.
    a=open_freeze(expected,raw,freeze_sha,gate_sha)
    need(time.time()<a['expires'],'expired deposit')
    p=grant_path(expected['releaseId'])
    fd,name=tempfile.mkstemp(prefix='.pending-',dir=str(GRANTS))
    try:
        with os.fdopen(fd,'wb') as f:
            os.fchmod(f.fileno(),0o600);private(os.fstat(f.fileno()),0o600)
            f.write(raw);f.flush();os.fsync(f.fileno())
        os.link(name,str(p),follow_symlinks=False)
    finally:
        os.unlink(name)
    fd=os.open(str(GRANTS),os.O_DIRECTORY|os.O_NOFOLLOW|os.O_RDONLY)
    try:os.fsync(fd)
    finally:os.close(fd)
    need(read_grant(expected['releaseId'])==raw,'deposit readback mismatch')
    return dict(deposited=expected['releaseId'],freezeSha256=freeze_sha,releaseGateSha256=gate_sha)


def engine():
    raw = read(ENGINE, 1024*1024)
    need(digest(raw) == ENGINE_SHA, 'unexpected closeout implementation')
    # No candidate import path, no bytecode cache, no second read after measuring the code.
    module = types.ModuleType('pinned_closeout')
    exec(compile(raw, str(ENGINE), 'exec'), module.__dict__)
    return module.execute


def match(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def strict_grant(expected,a):
    need(set(a) == {'format','action','batch','evidenceSha256','engineSha256','notBefore','expires','objects'}
         and a['format'] == FORMAT and a['action'] == 'APPLY_EXACT_CLOSEOUT', 'missing explicit apply grant')
    need(set(expected) == {'group','version','head','pins','releaseId','rollbackId','rollbackVersion','rollbackPins'}
         and expected == a['batch'] and expected['group'] == GROUP, 'independent release batch mismatch')
    for k, pat in [('version',VER),('head','[0-9a-f]{40}'),('pins',SHA),('releaseId',ID),
                   ('rollbackId',ID),('rollbackVersion',VER),('rollbackPins',SHA)]:
        need(match(pat,expected[k]), 'invalid batch identity')
    need(expected['releaseId'] != expected['rollbackId'] and expected['version'] != expected['rollbackVersion'],
         'no distinct rollback')
    scope=a['objects']
    need(isinstance(scope,dict) and scope, 'empty or nonexact evidence scope')
    for n, item in scope.items():
        need(match(r'(?:ops-(?:retry-)?stage-)?'+VER+r'-[a-f0-9]{8}',n) and
             set(item)=={'files','remove','rmdir'} and type(item['rmdir']) is bool, 'invalid object rule')
        files=item['files']; remove=item['remove']
        need(isinstance(files,dict) and files and isinstance(remove,list) and remove and
             remove==sorted(set(remove)) and set(remove)<=set(files) and
             item['rmdir']==(set(remove)==set(files)), 'ambiguous inventory or removal')
        need(all(match(r'[A-Za-z0-9][A-Za-z0-9_.-]*',k) and match(SHA,v) for k,v in files.items()),
             'unsafe file name or digest')

def open_freeze(expected,packet,freeze_sha,gate_sha):
    need(match(SHA,freeze_sha) and match(SHA,gate_sha) and digest(packet)==freeze_sha,'independent freeze digest mismatch')
    obj=parse(packet);need(set(obj)=={'releaseGate','grant'} and isinstance(obj['releaseGate'],str),'bad frozen packet')
    gate_bytes=obj['releaseGate'].encode('utf-8')
    need(digest(gate_bytes)==gate_sha,'different release gate bytes')
    g=parse(gate_bytes);a=obj['grant'];strict_grant(expected,a)
    # Existing releases can carry the group separately in the authorized shared job;
    # CLI group is mandatory and must equal the deposited batch and native release group.
    need(g['productionReleased'] is True and g['validationReleased'] is True and
         g['sha']==expected['head'] and g['version']==expected['version'] and
         g.get('group',expected['group'])==expected['group']==GROUP and
         type(g['windowStart']) is int and type(g['windowEnd']) is int and
         type(a['notBefore']) is int and type(a['expires']) is int and
         g['windowStart']<=a['notBefore']<a['expires']<=g['windowEnd'] and
         a['engineSha256']==ENGINE_SHA and match(SHA,a['evidenceSha256']),'release gate scope/window mismatch')
    return a


def allowed(expected, e, raw, a, now):
    strict_grant(expected,a)
    need(a['evidenceSha256'] == digest(raw) and a['engineSha256'] == ENGINE_SHA, 'freeze mismatch')
    need(type(a['notBefore']) is int and type(a['expires']) is int and type(e['expires']) is int and
         a['notBefore'] <= now < e['expires'] <= a['expires'], 'outside authorized closeout window')
    final, worker, native = e['final'], e['worker'], e['native']['native']
    need(e['format'] == 'delta-shared-closeout-v1' and e['group'] == GROUP and
         e['rollback'] == {'pins':expected['rollbackPins'],'version':expected['rollbackVersion']} and
         final['head'] == worker['head'] == final['result']['commit'] == expected['head'] and
         final['pin'] == worker['pin'] == final['result']['pins'] == expected['pins'] and
         final['result']['version'] == expected['version'] and worker['result'] == {'id':expected['releaseId'],'status':'SUCCEEDED'}
         and native['keptReleaseId'] == expected['releaseId'] and native['keptRollbackId'] == expected['rollbackId'],
         'frozen evidence does not belong to authorized release')
    need(set(a['objects'])==set(e['objects']),'evidence object scope mismatch')
    for n,item in a['objects'].items():
        if 'files' in e['objects'][n]:
            need(e['objects'][n]['files']==item['files'],'different archived seals')


def exact_plan(e,a,preview):
    p=preview['plan']; seal=canonical(p)
    need(set(preview)=={'plan','sha256'} and preview['sha256']==seal and p['binding']==canonical(e), 'invalid preview digest or binding')
    need(set(p)=={'objects','binding','retained'} and set(p['objects'])==set(a['objects']) and
         not (set(p['retained']) & set(a['objects'])), 'partial or expanded preview')
    for n, r in p['objects'].items():
        auth=a['objects'][n]
        need(set(r)=={'dir','entries','seals','remove','rmdir'} and r['rmdir'] is auth['rmdir'] and
             r['seals']==auth['files'] and set(r['entries'])==set(auth['files']) and
             r['remove']==auth['remove'], 'file list, digest or rmdir exceeds/differs from grant')
    return seal


def record(release_id, suffix, obj):
    safe(JOURNAL, True)
    need(JOURNAL.stat().st_mode & 0o077 == 0 and match(ID,release_id) and suffix in ('intent','receipt'), 'unsafe journal')
    raw=(json.dumps(obj,sort_keys=True,separators=(',',':'))+'\n').encode()
    fd=os.open(str(JOURNAL/(release_id+'.'+suffix+'.json')),
               os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW,0o600)
    with os.fdopen(fd,'wb') as f:
        f.write(raw); f.flush(); os.fsync(f.fileno())
    fd=os.open(str(JOURNAL),os.O_RDONLY|os.O_DIRECTORY|os.O_NOFOLLOW)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def closeout(expected, raw, freeze_sha, gate_sha):
    rid=expected['releaseId']
    grant_bytes=read_grant(rid)
    e=parse(raw); a=open_freeze(expected,grant_bytes,freeze_sha,gate_sha)
    allowed(expected,e,raw,a,time.time())
    safe(JOURNAL,True)
    need(not any(os.path.lexists(str(JOURNAL/(rid+'.'+s+'.json'))) for s in ('intent','receipt')),
         'already attempted; reconcile journal, do not retry')
    execute=engine()
    preview=execute(e,'preview'); seal=exact_plan(e,a,preview)
    # Revoked/replaced/expired grants fail even if the release is unchanged. The original
    # engine re-previews under its apply locks and checks this same digest before unlink.
    need(read_grant(rid)==grant_bytes,'grant revoked or replaced during preview')
    allowed(expected,e,raw,a,time.time())
    binding=dict(batch=expected,freezeSha256=freeze_sha,releaseGateSha256=gate_sha,evidenceSha256=digest(raw),planSha256=seal)
    record(rid,'intent',dict(binding,plan=preview['plan']))
    result=execute(e,'apply',seal)
    files=sum(len(v['remove']) for v in a['objects'].values())
    dirs=sum(v['rmdir'] for v in a['objects'].values())
    need(result['applied']==seal and type(result['removedFiles']) is int and result['removedFiles']==files
         and type(result['removedDirectories']) is int and result['removedDirectories']==dirs and
         result['retained']==preview['plan']['retained'], 'unconfirmed apply; reconcile')
    receipt=dict(binding,removedFiles=files,removedDirectories=dirs)
    record(rid,'receipt',receipt)
    return receipt


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('mode',choices=('deposit','closeout'))
    for k in ('group','freeze-sha256','release-gate-sha256','version','head','pins','release-id','rollback-id','rollback-version','rollback-pins'):
        p.add_argument('--'+k,required=True)
    x=p.parse_args()
    need(os.geteuid()==0 and sys.flags.isolated and not sys.flags.optimize,'root isolated unoptimized host interpreter required')
    raw=sys.stdin.buffer.read(MAX+1); need(0<len(raw)<=MAX,'bad evidence size')
    expected=dict(group=x.group,version=x.version,head=x.head,pins=x.pins,releaseId=x.release_id,rollbackId=x.rollback_id,
                  rollbackVersion=x.rollback_version,rollbackPins=x.rollback_pins)
    operation=deposit if x.mode=='deposit' else closeout
    print(json.dumps(operation(expected,raw,x.freeze_sha256,x.release_gate_sha256),sort_keys=True))


if __name__=='__main__':
    try:
        main()
    except (ValueError,TypeError,KeyError,OSError,subprocess.SubprocessError) as ex:
        sys.exit('STOP: '+(str(ex) if isinstance(ex,ValueError) else type(ex).__name__)+'; reconcile before retry')
