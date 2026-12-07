"""Local simulation only. Root deposit and no-replace checks, fake release engine for sequencing."""
import contextlib
import json
import os
import stat
from types import SimpleNamespace
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import release_closeout as c


def encoded(x):
    return (json.dumps(x,sort_keys=True)+'\n').encode()


class EngineIdentity(unittest.TestCase):
    def test_release_wrapper_pins_checked_in_engine_bytes(self):
        engine=Path(c.__file__).with_name('shared_stage_closeout.py')
        self.assertEqual(c.digest(engine.read_bytes()),c.ENGINE_SHA)


@unittest.skipUnless(os.name=='posix','Linux journal semantics')
class Tests(unittest.TestCase):
    def setUp(self):
        stack=contextlib.ExitStack(); self.addCleanup(stack.close); self.stack=stack
        self.root=Path(stack.enter_context(tempfile.TemporaryDirectory())).resolve()
        self.j=self.root/'journal';self.j.mkdir()
        self.grants=self.root/'grants';self.grants.mkdir()
        def safe(path,directory=False):
            if path==self.root:return
            c.need(self.root in path.parents and path.resolve(strict=True)==path and
                   (path.is_dir() if directory else path.is_file()),'fixture boundary')
        stack.enter_context(patch.multiple(c,JOURNAL=self.j,GRANTS=self.grants,safe=safe))
        # DrvFS may report 0777 despite chmod. Simulate root ownership/mode only;
        # still exercise real exclusive create/fsync and never monkeypatch plan matching.
        original=c.record
        def record(rid,suffix,obj):
            if self.j.stat().st_mode&0o077:
                p=self.j/(rid+'.'+suffix+'.json')
                with p.open('xb') as f:f.write(encoded(obj));f.flush();os.fsync(f.fileno())
            else:
                original(rid,suffix,obj)
        self.j.chmod(0o700)
        stack.enter_context(patch.object(c,'record',record))
        rid='66666666-aaaa-4bbb-9ccc-100000000001';prev='66666666-aaaa-4bbb-9ccc-100000000002'
        self.b=dict(group=c.GROUP,version='1.3.0',head='a'*40,pins='b'*64,releaseId=rid,rollbackId=prev,rollbackVersion='1.2.0',rollbackPins='c'*64)
        self.n='ops-retry-stage-1.1.0-abcdef12';files={'candidate.jar':'d'*64,'pins.json':'e'*64}
        self.e=dict(format='delta-shared-closeout-v1',group=c.GROUP,expires=1050,rollback=dict(version='1.2.0',pins='c'*64),
           final=dict(head='a'*40,pin='b'*64,result=dict(version='1.3.0',commit='a'*40,pins='b'*64)),
           worker=dict(head='a'*40,pin='b'*64,result=dict(id=rid,status='SUCCEEDED')),
           native={'native':dict(keptReleaseId=rid,keptRollbackId=prev)},objects={self.n:{'files':files.copy()}})
        self.a=dict(format=c.FORMAT,action='APPLY_EXACT_CLOSEOUT',batch=self.b.copy(),engineSha256=c.ENGINE_SHA,
              notBefore=900,expires=1100,evidenceSha256=c.digest(encoded(self.e)),objects={self.n:dict(files=files.copy(),remove=['candidate.jar'],rmdir=False)})
        self.p=dict(binding=c.canonical(self.e),objects={self.n:dict(dir=[1],entries=dict.fromkeys(files,[1]),seals=files.copy(),remove=['candidate.jar'],rmdir=False)},retained={'unregistered':'unregistered'})
        self.calls=[]
        def fake(e,mode,reviewed=None):
            self.calls.append((mode,reviewed))
            if mode=='preview':return dict(plan=self.p,sha256=c.canonical(self.p))
            self.assertEqual(reviewed,c.canonical(self.p));return dict(applied=reviewed,removedFiles=1,removedDirectories=0,retained=self.p['retained'])
        self.g=dict(sha=self.b['head'],version=self.b['version'],group=c.GROUP,productionReleased=True,validationReleased=True,windowStart=850,windowEnd=1200)
        self.fake=fake; self.actual_read=c.read_grant; self.real_engine=c.engine
        stack.enter_context(patch.object(c,'read_grant',lambda rid:self.packet()))
        stack.enter_context(patch.object(c,'engine',lambda:fake))
        stack.enter_context(patch.object(c.time,'time',lambda:1000))
    def packet(self):
        return encoded(dict(grant=self.a,releaseGate=encoded(self.g).decode()))
    def invoke(self):
        return c.closeout(self.b,encoded(self.e),c.digest(self.packet()),c.digest(encoded(self.g)))
    def denied(self):
        with self.assertRaises((ValueError,KeyError,TypeError,OSError)):self.invoke()
        self.assertNotIn('apply',[x[0] for x in self.calls])
    def test_success_journal_and_no_replay(self):
        result=self.invoke();seal=c.canonical(self.p)
        self.assertEqual(self.calls,[('preview',None),('apply',seal)])
        self.assertEqual(result['planSha256'],seal)
        self.assertEqual(json.loads(next(self.j.glob('*.receipt.json')).read_bytes()),result)
        self.assertEqual(json.loads(next(self.j.glob('*.intent.json')).read_bytes())['plan'],self.p)
        with self.assertRaises(ValueError):self.invoke()
        self.assertEqual(len(self.calls),2)
    def test_missing_authority_or_non_apply(self):
        for action in (None,True,'preview','APPLY_ALL'):
            with self.subTest(action=action):
                self.a['action']=action;self.denied()
        with patch.object(c,'read_grant',side_effect=FileNotFoundError):self.denied()
        self.assertFalse(self.calls)
    def test_stale_or_rebound(self):
        for k,v in [('pins','f'*64),('head','f'*40),('rollbackPins','f'*64),('releaseId',self.b['rollbackId']),('group','other')]:
            with self.subTest(k=k),patch.dict(self.b,{k:v}):self.denied()
        for k,v in [('evidenceSha256','f'*64),('engineSha256','f'*64),('notBefore',1001),('expires',1049)]:
            with self.subTest(k=k),patch.dict(self.a,{k:v}):self.denied()
        self.assertFalse(self.calls)
    def test_fresh_digest_does_not_fix_foreign_worker(self):
        self.e['worker']['result']['id']=self.b['rollbackId']
        self.a['evidenceSha256']=c.digest(encoded(self.e));self.denied()
    def test_expiry_revocation_just_before_apply(self):
        with patch.object(c.time,'time',side_effect=[1000,1050]):self.denied()
        with patch.object(c,'read_grant',side_effect=[self.packet(),b'changed']):self.denied()
        self.assertFalse(list(self.j.iterdir()))
    def test_plan_differences(self):
        row=self.p['objects'][self.n]
        for k,v in [('seals',{'candidate.jar':'1'*64,'pins.json':'e'*64}),('entries',{}),('remove',[]),
                    ('remove',['candidate.jar','pins.json']),('remove',['candidate.jar','candidate.jar']),('rmdir',True)]:
            with self.subTest(k=k,v=v),patch.dict(row,{k:v}):self.denied()
        for k,v in [('objects',{}),('objects',{self.n:row,'1.0.0-00000000':row}),('retained',{self.n:'hold'}),('binding','f'*64)]:
            with self.subTest(k=k),patch.dict(self.p,{k:v}):self.denied()
        self.assertFalse(list(self.j.iterdir()))
    def test_no_wildcards_no_range_no_empty(self):
        for k,v in [('files',{'../x':'d'*64}),('files',{'*':'d'*64}),('files',{'candidate.jar':'bad'}),('remove',[]),('remove',['*'])]:
            with self.subTest(k=k),patch.dict(self.a['objects'][self.n],{k:v}):self.denied()
        with patch.dict(self.a,objects={}):self.denied()
        self.assertFalse(self.calls)
    def test_bad_preview_digest(self):
        with patch.object(c,'engine',return_value=lambda e,m:{'sha256':'0'*64,'plan':self.p}):self.denied()
    def test_apply_drift_or_unknown_keeps_intent(self):
        def drift(e,m,s=None):
            if m=='apply':raise ValueError('preview changed; nothing applied')
            return self.fake(e,m,s)
        with patch.object(c,'engine',return_value=drift),self.assertRaises(ValueError):self.invoke()
        self.assertTrue(list(self.j.glob('*.intent.json')));self.assertFalse(list(self.j.glob('*.receipt.json')))
        with self.assertRaises(ValueError):self.invoke()
    def test_unconfirmed_counts(self):
        def bad(e,m,s=None):
            r=self.fake(e,m,s)
            if m=='apply':r['removedFiles']=False
            return r
        with patch.object(c,'engine',return_value=bad),self.assertRaises(ValueError):self.invoke()
        self.assertFalse(list(self.j.glob('*.receipt.json')))
    def test_only_new_host_bytes_accepted(self):
        current=Path(__file__).with_name('shared_stage_closeout.py').read_bytes()
        loader=self.real_engine
        with patch.object(c,'read',return_value=current):
            self.assertTrue(callable(loader()))
        with patch.object(c,'read',return_value=current+b' '),self.assertRaises(ValueError):
            loader()

    def test_duplicate_keys(self):
        with self.assertRaises(ValueError):c.parse(b'{"action":"no","action":"yes"}')
    def test_release_gate_denials(self):
        for k,v in [('productionReleased',False),('validationReleased',1),('sha','4'*40),('version','1.0.0'),('group','other'),('windowStart',999),('windowEnd',1001)]:
            with self.subTest(k=k),patch.dict(self.g,{k:v}):self.denied()
        for frozen,gate in [('f'*64,c.digest(encoded(self.g))),(c.digest(self.packet()),'f'*64)]:
            with self.assertRaises(ValueError):c.closeout(self.b,encoded(self.e),frozen,gate)
        self.assertFalse(self.calls)

    def test_legacy_gate_group_from_authorized_shared_job(self):
        del self.g['group'];self.invoke()
        self.assertEqual(len(self.calls),2)

    def test_required_permissions_owner_and_one_link(self):
        def test(mode,owner,group,links,expected):
            c.private(SimpleNamespace(st_mode=mode,st_uid=owner,st_gid=group,st_nlink=links),expected)
        test(stat.S_IFDIR|0o700,0,0,2,0o700);test(stat.S_IFREG|0o600,0,0,1,0o600)
        for args in [(stat.S_IFDIR|0o750,0,0,2,0o700),(stat.S_IFREG|0o640,0,0,1,0o600),
                     (stat.S_IFREG|0o600,1000,0,1,0o600),(stat.S_IFREG|0o600,0,1,1,0o600),
                     (stat.S_IFREG|0o600,0,0,2,0o600),(stat.S_IFLNK|0o600,0,0,1,0o600)]:
            with self.subTest(args=args),self.assertRaises(ValueError):test(*args)

    def test_exclusive_deposit_and_readback(self):
        # DrvFS permissions are not POSIX root modes. Only metadata predicate replaced here.
        # Exercise the real hard-link no-replace, fsync, size/inode, and no-follow operations.
        with patch.object(c,'private'),patch.object(c,'read_grant',self.actual_read):
            def send():
                return c.deposit(self.b,self.packet(),c.digest(self.packet()),c.digest(encoded(self.g)))
            s=send();rid=self.b['releaseId'];self.assertEqual(s['deposited'],rid)
            self.assertEqual(c.read_grant(rid),self.packet())
            with self.assertRaises(FileExistsError):send()
            self.assertFalse(list(self.grants.glob('.pending-*')))
            with self.assertRaises(ValueError):c.read_grant('../escape')
            f=self.grants/(rid+'.json');f.unlink();f.symlink_to(self.root/'missing')
            with self.assertRaises(OSError):c.read_grant(rid)
            with self.assertRaises(FileExistsError):send()

@unittest.skipUnless(os.name=='posix','Linux filesystem fixture')
class Integrated(unittest.TestCase):
    def test_frozen_index_single_lf_to_real_engine(self):
        import shared_stage_closeout as host
        from test_shared_stage_closeout import Closeout
        # Reuse the base module's release/rollback fixture. Freeze allowlist BEFORE preview.
        fixture=Closeout('test_success_noop_and_keeps')
        self.addCleanup(fixture.doCleanups);fixture.setUp()
        old=fixture.stages[0];snap=fixture.snaps[0];e=fixture.e
        e['objects']={k:e['objects'][k] for k in (old.name,snap.name)}
        signed=old/'signed-plan.json'; native=signed.read_bytes()+b'\n'
        signed.write_bytes(native); intent=old/'shared.publish-intent.json'; row=host.doc(intent)
        row['sha256']=c.digest(native);intent.write_bytes(encoded(row))
        # A frozen grant fixes ALL untouched native bytes even if the queue download lacked its LF.
        # Freeze from the fixture's before-state, never from a preview.
        frozen={d.name:{f.name:host.filehash(f) for f in d.iterdir()} for d in (old,snap)}
        fixture.historical_index()
        for item in e['objects'].values():
            item['priorSeal']['queueSha256']=c.digest(native[:-1])
        raw=encoded(e);final=e['final'];rb=e['rollback']
        b=dict(group=c.GROUP,head=final['head'],pins=final['pin'],version=final['result']['version'],
               releaseId=fixture.ids[-1],rollbackId=fixture.ids[-2],rollbackPins=rb['pins'],rollbackVersion=rb['version'])
        limits={name:dict(files=files,remove=sorted(files),rmdir=True) for name,files in frozen.items()}
        grant=dict(format=c.FORMAT,action='APPLY_EXACT_CLOSEOUT',batch=b,evidenceSha256=c.digest(raw),
                   engineSha256=c.ENGINE_SHA,notBefore=int(c.time.time())-30,expires=e['expires'],objects=limits)
        gate=encoded(dict(sha=b['head'],version=b['version'],group=c.GROUP,productionReleased=True,
             validationReleased=True,windowStart=grant['notBefore'],windowEnd=grant['expires']))
        packet=encoded(dict(grant=grant,releaseGate=gate.decode()))
        events=[]
        with patch.object(c,'read_grant',return_value=packet),patch.object(c,'engine',return_value=host.execute), \
             patch.object(c,'JOURNAL',fixture.root/'test-journal'),patch.object(c,'safe',lambda *args:None), \
             patch.object(c,'record',side_effect=lambda rid,k,obj:events.append(k)):
            result=c.closeout(b,raw,c.digest(packet),c.digest(gate))
        self.assertEqual(events,['intent','receipt']);self.assertEqual(result['removedDirectories'],2)
        self.assertEqual(result['removedFiles'],sum(len(v) for v in frozen.values()))
        self.assertFalse(snap.exists());self.assertFalse(old.exists());self.assertTrue(fixture.snaps[1].exists())
        archived=host.W/'stage-evidence'/fixture.ids[0]/old.name/'signed-plan.json'
        self.assertEqual(host.filehash(archived),c.digest(native))


if __name__=='__main__':
    unittest.main()
