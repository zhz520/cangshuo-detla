"""Linux-only local fixtures. No Docker, SSH, production access or privileged operation."""
import contextlib
import datetime as dt
import json
import os
import shutil
import stat
import tempfile
import time
import unittest
from pathlib import Path
from unittest.mock import patch

import shared_stage_closeout as m


REAL_GUARDS=m.guards
REAL_BUSY=m.busy


def put(f,obj):
    f.parent.mkdir(parents=True,exist_ok=True)
    f.write_bytes(json.dumps(obj,sort_keys=True).encode() if not isinstance(obj,bytes) else obj)


@unittest.skipUnless(os.name=='posix','Linux directory descriptors required')
class Closeout(unittest.TestCase):
    def setUp(self):
        root=Path(self.enter(tempfile.TemporaryDirectory())).resolve()
        self.root=root; g=root/'shared';w=root/'state';p=root/'pilot';b=w/'release-preflight-backups'
        self.enter(patch.multiple(m,G=g,W=w,P=p,B=b))
        # DrvFS is not a root-owned production FS. Replace ownership check only; enforce path/type/link constraints.
        def sandbox(f,directory=False):
            m.need(root in f.parents and not any(q.is_symlink() for q in (f,)+tuple(q for q in f.parents if root in q.parents)),'escaped sandbox')
            st=f.lstat()
            m.need(stat.S_ISDIR(st.st_mode) if directory else stat.S_ISREG(st.st_mode) and st.st_nlink==1,'unsafe fixture')
            return f
        self.enter(patch.object(m,'safe',sandbox))
        self.enter(patch.object(m,'guards',lambda apply:contextlib.nullcontext(None)))
        def command(*args):
            if args==('systemctl','is-active','cangshuo-shared-worker.service'):
                return 'active'
            if '{{.State.Health.Status}}' in args:
                return 'healthy\n'*10
            if args[:2]==('docker','inspect'):
                k=args[-1][len('kk-520-demo-'):]
                return '2 kk-520-'+k+':1.2.0-33333333'
            if args[:3]==('docker','image','inspect'):
                return '1'
            self.fail('unexpected command')
        self.enter(patch.object(m,'run',command))
        self.enter(patch.object(m,'references',lambda image:lambda f:False))
        self.enter(patch.object(m,'busy',lambda f:False))
        for d in [w/'inbox',w/'processing',p/'releases',b]:d.mkdir(parents=True,exist_ok=True)
        put(g/'shared-worker.json',dict(allow_execute=True,service_group_id=m.GROUP,repository='zhz520/cangshuo-detla',root=str(g),state_dir=str(w)))
        self.ids=['00000000-0000-0000-0000-'+str(i).zfill(12) for i in range(3)]
        self.meta=[];self.stages=[];self.snaps=[];rows=[]
        for i,ident in enumerate(self.ids):
            ver='1.'+str(i)+'.0';h=str(i+1)*40;suffix=ver+'-'+h[:8]
            d=g/(('ops-stage-' if i==0 else 'ops-retry-stage-')+suffix); snap=b/suffix
            self.stages.append(d);self.snaps.append(snap)
            hashes={}
            live=g/'releases'/ident
            put(live/'backend/delta-admin.jar',('jar'+ver).encode())
            hashes['backend']=m.filehash(live/'backend/delta-admin.jar')
            for k in ('admin','h5'):
                put(live/k/'index.html',('static'+ver+k).encode())
                hashes[k]=m.tree_build(live/k);put(live/k/'cangshuo-version.json',dict(component=k,version=ver,buildId=hashes[k]))
            put(d/'candidate.jar',('jar'+ver).encode())
            meta=dict(head=h,version=ver,oldHead=self.meta[-1]['head'] if i else '0'*40,
                      builds=hashes,newIds=dict.fromkeys(m.PART,str(i)),oldBuilds=self.meta[-1]['builds'] if i else {},
                      oldIds=self.meta[-1]['newIds'] if i else {},worker={'imageId':'sha256:'+'a'*64},
                      inputs={'candidate.jar':hashes['backend']},assets={k:{'sha256':m.dig((k+h).encode())} for k in m.PART},
                      start=int(time.time())-900,end=int(time.time())+3600)
            put(d/'pins.json',meta);self.meta.append(meta);pin=m.filehash(d/'pins.json')
            sums={}
            for n in m.SNAP:
                put(snap/n,('pre'+n+ver).encode());sums[n]=m.filehash(snap/n)
            put(d/'signed-plan.json',{'opaque':'signed fixture '+ver})
            put(d/'shared.publish-intent.json',dict(id=ident,pins=pin,sha256=m.filehash(d/'signed-plan.json')))
            earlier=str(g/'releases'/self.ids[max(i-1,0)])
            put(snap/'backup.json',dict(pins=pin,previous=earlier,sums=sums))
            put(d/'shared.ready.json',dict(pins=pin,previous=earlier,backup=str(snap),sums=sums,dbs={t:'db'+t for t in m.TEN}))
            put(d/'shared.started.json',dict(pins=pin));put(d/'shared.native.json',dict(result='VALID'))
            for tenant in m.TEN:
                put(d/(tenant+'.preflight.json'),dict(pins=pin,db='db'+tenant,dump=sums[tenant+'.sql.gz'],oldMismatches=0,newMismatches=0,finance=12))
            put(w/'installed-plans'/ident,dict(id=ident,serviceGroupId=m.GROUP,targetVersion=ver,tenants=sorted(m.TEN),
                      packages=[dict(component=k,sha256=meta['assets'][k]['sha256']) for k in m.PART]))
            rows.append(dict(releaseId=ident,result='SUCCEEDED',targetVersion=ver,serviceGroupId=m.GROUP,tenants=sorted(m.TEN),at='2026-01-0'+str(i+1)+'T00:00:00+00:00'))
        put(w/'audit.jsonl',''.join(json.dumps(v)+'\n' for v in rows).encode())
        ident=self.ids[-1];prev=self.ids[-2];live=g/'releases'/ident;(g/'current').symlink_to(live,target_is_directory=True)
        put(w/'current.json',dict(release=ver,components=dict.fromkeys(m.PART,ver),releaseId=ident))
        native={}
        for n in m.NATIVE:
            f=w/'backups'/ident/n;put(f,('db'+n).encode());native[n]=dict(size=f.stat().st_size,sha256=m.filehash(f))
        put(w/'retention'/(ident+'.json'),dict(current=ident,previousRelease=prev,previousPath=str(g/'releases'/prev),backup=native))
        pilot=p/'releases'/('retry-stage-'+suffix);put(pilot/'pins.json',meta)
        pb=p/'backups'/(suffix+'-retry');sums={}
        for n in ('520.sql.gz','files.tar.gz','active.json'):
            put(pb/n,{'services':{k:{'image':'kk-520-'+k+':1.1.0-22222222'} for k in m.PART}} if n=='active.json' else b'pilot');sums[n]=m.filehash(pb/n)
        put(pb/'backup.json',dict(pins=pin,sums=sums))
        active=p/'active.compose.json';put(active,dict(services={k:{'image':'kk-520-'+k+':'+suffix} for k in m.PART}))
        put(pilot/'520.switch.json',dict(pins=pin,backup=str(pb),sums=sums,active=str(active),new=m.filehash(active)))
        put(pilot/'520.confirmed.json',dict(commit=h,pins=pin,backupManifest=m.filehash(pilot/'520.switch.json')))
        now=int(time.time())-5
        final=dict(head=h,pin=pin,start=now-2,end=now+2,result=dict(commit=h,pins=pin,version=ver,healthy=10,readOnly=True,
              finance=dict.fromkeys(m.FIVE,12),publicAndOriginBuilds=dict.fromkeys(m.FIVE,3),fixtureSourceTenants=sorted(m.FIVE),
              ownFile200=5,crossFile404=40,missing751Controls404=0))
        pages=[dict(site=k,entry=entry,width=width,status=200,layout=dict(viewport=width,content=width),
               observedAt=dt.datetime.fromtimestamp(now,dt.timezone.utc).strftime('%Y-%m-%dT%H:%M:%S.%fZ')) for k,entry,width in
               [('h5','/',390),('admin','/',1440),('admin','/h5',390)]]
        obs=dict(builds={k:dict(version=ver,buildId=hashes[k]) for k in m.PART},pages=pages)
        self.e=dict(format='delta-shared-closeout-v1',group=m.GROUP,review=dict(externalHoldsAndIndirectReferencesCleared=True,ticket='fixture'),
              rollback=dict(version=self.meta[1]['version'],pins=m.filehash(self.stages[1]/'pins.json')),expires=now+900,
              final=final,worker=dict(head=h,pin=pin,start=now-10,end=now-8,result=dict(id=ident,status='SUCCEEDED')),
              native=dict(native=dict(keptReleaseId=ident,keptRollbackId=prev),applied='a'*64,rollback=self.meta[1]['version']),
              browser=dict(head=h,readOnly=True,engine='test',results=sorted(m.FIVE),observations=dict.fromkeys(m.FIVE,obs)),objects={})
        for i in range(3):
            for d in (self.stages[i],self.snaps[i]):
                self.e['objects'][d.name]=dict(head=self.meta[i]['head'],pins=m.filehash(self.stages[i]/'pins.json'),
                    stage=self.stages[i].name,releaseId=self.ids[i],readySha256=m.filehash(self.stages[i]/'shared.ready.json'),
                    files={f.name:m.filehash(f) for f in d.iterdir()})
    def enter(self,cm):
        v=cm.__enter__();self.addCleanup(cm.__exit__,None,None,None);return v

    def preview(self):
        return m.execute(self.e,'preview')

    def test_success_noop_and_keeps(self):
        p=self.preview();self.assertTrue((self.stages[0]/'candidate.jar').exists())
        self.assertEqual(set(p['plan']['objects']),{self.stages[0].name,self.snaps[0].name})
        r=m.execute(self.e,'apply',p['sha256'])
        self.assertEqual((r['removedFiles'],r['removedDirectories']),(7,1))
        self.assertTrue((self.stages[0]/'shared.ready.json').is_file())
        self.assertFalse((self.stages[0]/'candidate.jar').exists());self.assertFalse(self.snaps[0].exists())
        self.assertTrue(all(d.exists() for d in self.stages[1:]+self.snaps[1:]))
        self.assertFalse(self.preview()['plan']['objects'])

    def test_full_directory_only_with_archive(self):
        d=self.stages[0];i=self.e['objects'][d.name];i['archivedReceipts']=True
        self.assertNotIn(d.name,self.preview()['plan']['objects'])
        for n in m.RECORDS|{'pins.json'}:
            put(m.W/'stage-evidence'/self.ids[0]/d.name/n,(d/n).read_bytes())
        p=self.preview();m.execute(self.e,'apply',p['sha256'])
        self.assertFalse(d.exists());self.assertTrue((m.W/'stage-evidence'/self.ids[0]/d.name/'shared.ready.json').exists())

    def test_scope_and_authorization(self):
        p=self.preview()
        for val in (None,'', 'f'*64):
            with self.assertRaises(m.Stop):m.execute(self.e,'apply',val)
        self.e['review']['externalHoldsAndIndirectReferencesCleared']=False
        with self.assertRaises(m.Stop):m.execute(self.e,'apply',p['sha256'])
        self.e['review']['externalHoldsAndIndirectReferencesCleared']=True
        self.e['objects']['../tenant']={}
        with self.assertRaises(m.Stop):self.preview()

    def test_drift_and_unregistered_audit(self):
        p=self.preview();f=self.stages[0]/'financial-audit.json';put(f,b'keep')
        with self.assertRaises(m.Stop):m.execute(self.e,'apply',p['sha256'])
        self.assertEqual(f.read_bytes(),b'keep');self.assertTrue(self.snaps[0].exists())

    def test_gate_current_backups_and_rollback(self):
        for f in [m.G/'releases'/self.ids[1]/'backend/delta-admin.jar',m.G/'releases'/self.ids[1]/'admin/index.html',
                  self.snaps[2]/'742.sql.gz',m.W/'backups'/self.ids[-1]/'tenant-742.sql']:
            original=f.read_bytes();put(f,b'bad')
            with self.subTest(f=f),self.assertRaises(m.Stop):self.preview()
            put(f,original)

    def pilot_receipt(self, suffix='retry'):
        batch='1.2.0-33333333'
        stage=m.P/'releases'/('retry-stage-'+batch)
        switch=stage/'520.switch.json'
        receipt=stage/'520.confirmed.json'
        snapshot=m.P/'backups'/(batch+'-'+suffix)
        if suffix=='patch':
            shutil.copytree(m.P/'backups'/(batch+'-retry'),snapshot)
            meta=m.doc(snapshot/'backup.json')
            put(snapshot/'backup.json',dict(meta,schemaUnchanged=True))
            self.reseal_pilot(switch,receipt,str(snapshot))
        return snapshot,switch,receipt

    def reseal_pilot(self,switch,receipt,path):
        put(switch,dict(m.doc(switch),backup=path))
        put(receipt,dict(m.doc(receipt),backupManifest=m.filehash(switch)))

    def test_verified_retry_and_patch_snapshot_yield_same_plan(self):
        before=self.preview()
        self.pilot_receipt('patch')
        self.assertEqual(self.preview(),before)

    def test_backup_path_never_inferred_or_normalized_into_scope(self):
        snapshot,switch,receipt=self.pilot_receipt()
        outside=self.root/'elsewhere'/snapshot.name
        shutil.copytree(snapshot,outside)
        for path in (str(snapshot)+'-copy',str(snapshot).replace('-retry','-PATCH'),
                     str(snapshot).replace('33333333','22222222'),str(outside),
                     str(snapshot.parent)+'/../backups/'+snapshot.name,
                     str(snapshot.parent)+'//'+snapshot.name,
                     snapshot.name):
            self.reseal_pilot(switch,receipt,path)
            with self.subTest(path=path),self.assertRaisesRegex(m.Stop,'pilot snapshot path'):
                self.preview()

    def test_patch_confirmation_and_each_digest_are_required(self):
        snapshot,switch,receipt=self.pilot_receipt('patch')
        for f in (receipt,switch,snapshot/'backup.json'):
            original=f.read_bytes()
            f.unlink()
            with self.subTest(missing=f.name),self.assertRaises((m.Stop, FileNotFoundError)):
                self.preview()
            put(f,original)
        original=m.doc(receipt)
        put(receipt,dict(original,backupManifest='0'*64))
        with self.assertRaisesRegex(m.Stop,'520 confirmation'):
            self.preview()
        put(receipt,original)
        with patch.object(m,'filehash',wraps=m.filehash) as check:
            put(snapshot/'520.sql.gz',b'changed')
            with self.assertRaisesRegex(m.Stop,'backup fingerprint mismatch'):
                self.preview()
            self.assertTrue(any(c.args==(snapshot/'520.sql.gz',) for c in check.call_args_list))

    def test_patch_requires_actual_schema_receipt_and_no_symlink(self):
        snapshot,switch,receipt=self.pilot_receipt('patch')
        bm=snapshot/'backup.json'
        original=m.doc(bm)
        for flag in (None,False,1,'true'):
            put(bm,dict(original,schemaUnchanged=flag))
            with self.subTest(flag=flag),self.assertRaisesRegex(m.Stop,'patch snapshot schema receipt'):
                self.preview()
        put(bm,original)
        other=snapshot.with_name(snapshot.name+'-outside')
        snapshot.rename(other)
        snapshot.symlink_to(other,target_is_directory=True)
        with self.assertRaisesRegex(m.Stop,'escaped sandbox'):
            self.preview()

    def test_journal_busy_queue(self):
        for f in [m.W/'journal.json',m.W/'execute.lock',m.W/'maintenance.flag',m.W/'inbox/one',m.W/'processing/one']:
            put(f,b'busy')
            with self.subTest(f=f),self.assertRaises(m.Stop):self.preview()
            f.unlink()

    def test_acceptance_not_from_another_batch(self):
        for d,k,val in [(self.e['worker'],'head','f'*40),(self.e['final']['result'],'ownFile200',0),
                    (self.e['browser'],'results',['520']),(self.e,'expires',0),(self.e['native']['native'],'keptRollbackId',self.ids[0])]:
            original=d[k];d[k]=val
            with self.subTest(k=k),self.assertRaises(m.Stop):self.preview()
            d[k]=original

    def test_held_inode_and_snapshot_tamper(self):
        f=self.stages[0]/'candidate.jar'
        put(m.W/'preserved-backups'/'case'/'receipt.json',dict(pins='0'*64,files=[dict(set='test',name=f.name,size=f.stat().st_size,inode=f.stat().st_ino)]))
        self.assertNotIn(self.stages[0].name,self.preview()['plan']['objects'])
        put(self.snaps[0]/'742.sql.gz',b'mismatch')
        self.assertNotIn(self.snaps[0].name,self.preview()['plan']['objects'])

    def test_open_and_alias(self):
        f=self.stages[0]/'candidate.jar'
        with patch.object(m,'busy',lambda p:p==f):
            self.assertNotIn(f.parent.name,self.preview()['plan']['objects'])
        old=f.read_bytes();f.unlink();src=self.stages[1]/'candidate.jar';f.symlink_to(src)
        self.assertNotIn(f.parent.name,self.preview()['plan']['objects'])
        self.assertNotIn(self.snaps[0].name,self.preview()['plan']['objects'])
        self.assertNotEqual(old,src.read_bytes())

    def test_worker_mount_exception_is_exact(self):
        f=self.stages[0]/'candidate.jar';wid='id';image='sha'
        row=['/delta-shared-worker',wid,image,'bind',str(m.G.parent),str(m.G.parent)]
        self.assertFalse(m.mount_blocked(f,row,wid,image))
        for k,v in [(0,'/other'),(1,'stale'),(2,'different'),(3,'volume'),(5,'/mnt')]:
            rr=row[:];rr[k]=v
            self.assertTrue(m.mount_blocked(f,rr,wid,image))
        self.assertTrue(m.mount_blocked(f,row[:4]+[str(f.parent)]*2,wid,image))

    def historical_index(self):
        d=self.stages[0];b=self.snaps[0];ready=m.doc(d/'shared.ready.json')
        put(m.W/'processed'/(self.ids[0]+'.json.abcdef01'),(d/'signed-plan.json').read_bytes())
        for path in (d,b):
            item=self.e['objects'][path.name]
            del item['files'];del item['readySha256']
            marks={}
            for f in b.iterdir():
                st=f.stat();marks[f.name]=[st.st_dev,st.st_ino,st.st_mode,st.st_size,st.st_mtime_ns,st.st_ctime_ns]
            item['priorSeal']=dict(previousRelease=Path(ready['previous']).name,sumsSha256=m.canonical(ready['sums']),
                snapshotMarks=marks,queueSha256=m.filehash(d/'signed-plan.json'))
        self.e['objects'][d.name]['archiveOnApply']=True

    def test_historical_seals_archive_apply_and_report(self):
        self.historical_index();d=self.stages[0];b=self.snaps[0]
        archive=m.W/'stage-evidence'/self.ids[0]/d.name
        pre=self.preview();self.assertFalse(archive.exists());self.assertEqual(set(pre['plan']['objects']),{d.name,b.name})
        expect={n:m.filehash(d/n) for n in m.RECORDS|{'pins.json'}}
        out=m.execute(self.e,'apply',pre['sha256'])
        self.assertEqual(out['removedDirectories'],2);self.assertFalse(d.exists());self.assertFalse(b.exists())
        self.assertEqual(expect,{f.name:m.filehash(f) for f in archive.iterdir()})
        self.assertTrue(self.snaps[1].is_dir())

    def test_historical_marks_or_sum_drift(self):
        self.historical_index();d=self.stages[0];b=self.snaps[0]
        self.e['objects'][b.name]['priorSeal']['snapshotMarks']['742.sql.gz'][1]+=1
        self.assertNotIn(b.name,self.preview()['plan']['objects']);self.assertNotIn(d.name,self.preview()['plan']['objects'])
        self.e['objects'][d.name]['priorSeal']['sumsSha256']='f'*64
        self.assertFalse(self.preview()['plan']['objects'])

    def test_linux_flock_and_worker_exclusion(self):
        import fcntl
        for f in (m.P/'.520-deploy.lock',m.W/'.delta1390-ops.lock'):
            put(f,b'')
        # Use real kernel flock/O_EXCL on fixture files, not the simulated guard.
        with REAL_GUARDS(False):
            self.assertFalse((m.W/'execute.lock').exists())
        with REAL_GUARDS(True) as mine:
            self.assertIsNotNone(mine);m.idle(mine)
            with self.assertRaises((BlockingIOError,m.Stop)):
                with REAL_GUARDS(False):
                    self.fail('concurrent operation admitted')
        self.assertFalse((m.W/'execute.lock').exists())
        put(m.W/'execute.lock',b'foreign')
        with self.assertRaises(m.Stop):
            with REAL_GUARDS(True):
                self.fail('foreign lock ignored')
        self.assertEqual((m.W/'execute.lock').read_bytes(),b'foreign')

    def test_protection_probe_on_real_open_file(self):
        f=self.stages[0]/'candidate.jar'
        with f.open('rb') as rd:
            self.assertTrue(REAL_BUSY(f))
            self.assertTrue(rd.read(1))

    def test_both_stage_names_and_preserved_subtrees(self):
        d=self.stages[0];other=m.G/d.name.replace('ops-stage-','ops-retry-stage-')
        other.mkdir()
        p=self.preview()
        self.assertNotIn(d.name,p['plan']['objects'])
        self.assertNotIn(self.snaps[0].name,p['plan']['objects'])
        self.assertTrue(other.is_dir())

    def test_independent_seal_and_postpreview_replacement(self):
        i=self.e['objects'][self.stages[0].name];i['files']['candidate.jar']='f'*64
        self.assertNotIn(self.stages[0].name,self.preview()['plan']['objects'])
        i['files']['candidate.jar']=m.filehash(self.stages[0]/'candidate.jar')
        p=self.preview();f=self.stages[0]/'candidate.jar';s=f.read_bytes();f.unlink();put(f,s)
        with self.assertRaises(m.Stop):m.execute(self.e,'apply',p['sha256'])


class HistoricalQueueBytes(unittest.TestCase):
    def setUp(self):
        ctx=tempfile.TemporaryDirectory();self.addCleanup(ctx.cleanup)
        self.w=Path(ctx.name);self.d=self.w/'ops-retry-stage-1.43.0-deadbeef';self.ident='00000000-0000-0000-0000-000000000001'
        pp=patch.object(m,'W',self.w);pp.start();self.addCleanup(pp.stop)
        pp=patch.object(m,'safe',lambda p,*_:p);pp.start();self.addCleanup(pp.stop)
        self.f=self.w/'processed'/(self.ident+'.json.1234abcd')
        self.item=dict(releaseId=self.ident,pins='a'*64,head='deadbeef'+'a'*32,priorSeal={})
        self.audit=dict(releaseId=self.ident,result='SUCCEEDED',serviceGroupId=m.GROUP,targetVersion='1.43.0',tenants=sorted(m.TEN))
    def set_bytes(self,raw,queue):
        put(self.d/'signed-plan.json',raw);put(self.f,raw)
        self.item['priorSeal']['queueSha256']=m.dig(queue)
        put(self.d/'shared.publish-intent.json',dict(id=self.ident,pins=self.item['pins'],sha256=m.dig(raw)))
    def check(self):
        m.historical_queue(self.d,self.item,self.audit)
    def test_exact_and_one_lf_only(self):
        for raw,queue in [(b'sample',b'sample'),(b'sample\n',b'sample\n'),(b'sample\n',b'sample')]:
            self.set_bytes(raw,queue);self.check()
        for raw in (b'sample\n\n',b'sample\r\n',b'sample ',b'sample \n',b' sample\n',b'sam ple\n'):
            self.set_bytes(raw,b'sample')
            with self.assertRaises(m.Stop):self.check()
    def test_native_bytes_never_normalized(self):
        self.set_bytes(b'sample\n',b'sample');put(self.f,b'sample')
        with self.assertRaises(m.Stop):self.check()
        self.set_bytes(b'sample\n',b'sample');p=self.d/'shared.publish-intent.json';j=m.doc(p);j['sha256']=m.dig(b'sample');put(p,j)
        with self.assertRaises(m.Stop):self.check()
    def test_missing_or_duplicate_native_copy(self):
        self.set_bytes(b'sample',b'sample');self.f.unlink()
        with self.assertRaises(m.Stop):self.check()
        self.set_bytes(b'sample',b'sample');put(self.w/'processed'/(self.ident+'.json.22222222'),b'sample')
        with self.assertRaises(m.Stop):self.check()
    def test_wrong_intent_and_audit(self):
        self.set_bytes(b'sample',b'sample');j=m.doc(self.d/'shared.publish-intent.json');j['id']='different';put(self.d/'shared.publish-intent.json',j)
        with self.assertRaises(m.Stop):self.check()
        self.set_bytes(b'sample',b'sample')
        for k,v in [('releaseId','bad'),('result','FAILED'),('serviceGroupId','other'),('targetVersion','1.42.0'),('tenants',[])]:
            with patch.dict(self.audit,{k:v}),self.assertRaises(m.Stop):self.check()


if __name__=='__main__':
    unittest.main()
