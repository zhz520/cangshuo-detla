"""Bounded, serial Windows profile for the owned OrderLifecycleMySqlIT gate (no existing targets)."""
import hashlib
import json
import shutil
import os
from pathlib import Path
import re
import subprocess
import tempfile
import time
from threading import Thread

# MiB. Heap/metaspace/code/direct are JVM limits; native/thread allowance is a budget, not a hard RSS cap.
VM = {"compile": (352, 144, 40, 24, 144), "junit": (192, 128, 32, 16, 112)}
MYSQL_MIB = 448
HOST_ALLOWANCE = 80   # driver, CLI and VM overhead outside mysqld's cgroup
RAM_RESERVE = 288
COMMIT_RESERVE = 768


def budget(where, available=None):
    if where not in ("compile", "before_mysql", "before_junit"):
        raise ValueError("unknown memory phase")
    java = sum(VM["compile" if where == "compile" else "junit"])
    container = 0 if where == "compile" else MYSQL_MIB
    need = java + container + HOST_ALLOWANCE
    ram, commit = available if available is not None else available_mib()
    return {"phase": where, "jvmBudgetMiB": java, "mysqlBudgetMiB": container,
            "hostAllowanceMiB": HOST_ALLOWANCE, "physicalReserveMiB": RAM_RESERVE, "commitReserveMiB": COMMIT_RESERVE,
            "requiredPhysicalMiB": need + RAM_RESERVE, "requiredCommitMiB": need + COMMIT_RESERVE,
            "availablePhysicalMiB": ram, "availableCommitMiB": commit,
            "admitted": ram >= need + RAM_RESERVE and commit >= need + COMMIT_RESERVE}


def available_mib():
    import ctypes
    from ctypes import wintypes
    if os.name != "nt":
        raise RuntimeError("the low-memory profile currently measures Windows commit and physical memory only")
    class Status(ctypes.Structure):
        _fields_ = [("length", wintypes.DWORD), ("load", wintypes.DWORD)] + [
            (key, ctypes.c_ulonglong) for key in ("totalRam","ram","totalCommit","commit","totalVirt","virt","ext")]
    status = Status()
    status.length = ctypes.sizeof(status)
    if not ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
        raise ctypes.WinError()
    return status.ram >> 20, status.commit >> 20


def admit(phase, charged=0):
    ram, commit = available_mib()
    # Credit only verified, already resident anonymous pages in this exact cgroup (not cache or the cap).
    plan = budget(phase, (ram, commit))
    if charged:
        if phase != "before_junit" or not 0 <= charged <= MYSQL_MIB:
            raise ValueError("invalid charged memory")
        plan["mysqlAlreadyChargedMiB"] = charged
        plan["requiredPhysicalMiB"] -= charged
        # Windows commit vs Linux cgroup RSS accounting is not identical: do not credit commit.
        plan["admitted"] = ram >= plan["requiredPhysicalMiB"] and commit >= plan["requiredCommitMiB"]
    print(json.dumps(plan), flush=True)
    if not plan["admitted"]:
        raise RuntimeError(f"deferred: insufficient memory before {phase}; no next load started")
    return plan


def digest(path):
    with path.open("rb") as stream:
        h = hashlib.sha256()
        for block in iter(lambda: stream.read(256 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def vm_options(phase, stage):
    heap, meta, code, direct, _ = VM[phase]
    return [f"-Xmx{heap}m", "-Xms32m", f"-XX:MaxMetaspaceSize={meta}m", f"-XX:ReservedCodeCacheSize={code}m",
            f"-XX:MaxDirectMemorySize={direct}m", "-Xss512k", "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1",
            "-XX:TieredStopAtLevel=1", "-XX:+ExitOnOutOfMemoryError", "-Duser.timezone=UTC", "-Dfile.encoding=UTF-8",
            f"-Duser.home={stage}", f"-Djava.io.tmpdir={stage}", f"-XX:ErrorFile={stage}/hs_err_pid%p.log"]


def env_for(stage, jdk):
    env = {k:v for k,v in os.environ.items() if k.upper() in {"SYSTEMROOT","COMSPEC","WINDIR","PATHEXT","SYSTEMDRIVE","PATH"}}
    env.update(JAVA_HOME=str(jdk), PATH=str(jdk/"bin")+os.pathsep+env["PATH"], TEMP=str(stage), TMP=str(stage),
               TMPDIR=str(stage), MAVEN_SKIP_RC="1")
    return env


def watch(cmd, env, stage, output, timeout, record):
    # Launch java.exe directly: stopping it can't leave an mvn.cmd child running.
    # Keep only the compiler's resolved classpath; never save Maven -X output or application stdout.
    with subprocess.Popen(cmd, cwd=stage, env=env, stdout=subprocess.PIPE if output else subprocess.DEVNULL,
                          stderr=subprocess.STDOUT) as proc:
        def drain():
            with proc.stdout as pipe, output.open("wb") as log:
                for line in pipe:
                    if b") testPath = [" in line and b"delta-admin" in line:
                        log.write(line)
        thread = Thread(target=drain, daemon=True) if output else None
        if thread: thread.start()
        start = time.monotonic()
        record["pid"] = proc.pid
        try:
            while proc.poll() is None:
                ram, commit = available_mib()
                record["minObservedRAMMiB"] = min(record.get("minObservedRAMMiB",ram),ram)
                record["minObservedCommitMiB"] = min(record.get("minObservedCommitMiB",commit),commit)
                if ram < RAM_RESERVE or commit < COMMIT_RESERVE or time.monotonic()-start >= timeout:
                    record["stopped"] = "reserve" if ram < RAM_RESERVE or commit < COMMIT_RESERVE else "timeout"
                    raise RuntimeError("low-memory process stopped: "+record["stopped"])
                time.sleep(.4)
            return proc.returncode
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait(timeout=10)
            if thread: thread.join(5)
            record.update(exit=proc.returncode, elapsedSeconds=round(time.monotonic()-start,2))


def classpath_from_log(log, stage, repo):
    # Compiler 3.11.0 exposes ${project.testClasspathElements} as (f) testPath. Never glob the whole cache.
    binding = re.compile(r"^\[DEBUG\]\s+\([fs]\) testPath = \[(.+)\]$")
    candidates = []
    with log.open(encoding="utf-8", errors="replace") as lines:
        for line in lines:
            line = re.sub(r"\x1b\[[;\d]*m", "", line).strip()
            match = binding.fullmatch(line)
            if not match: continue
            entries = [Path(p).resolve() for p in match[1].split(", ")]
            if entries and entries[0] == stage/"delta-admin/target/test-classes":
                candidates.append(entries)
    if len(candidates) != 1:
        raise RuntimeError("no unique admin compiler testPath; no MySQL started")
    paths = candidates[0]
    for p in paths:
        if p.is_relative_to(stage):
            if p not in (stage/"delta-admin/target/test-classes",) and not (
                    p.parent.name == "target" and p.name == "classes" and p.parent.parent.parent == stage):
                raise RuntimeError("non-reactor output on testPath")
        elif not p.is_relative_to(repo) or p.suffix != ".jar" or p.is_relative_to(repo/"com/delta"):
            raise RuntimeError("unexpected external or stale reactor dependency")
        if not p.exists():
            raise RuntimeError("missing testPath entry")
    # A real build must resolve only canonical reactor modules from this fresh snapshot.
    for name in ("delta-admin","delta-order","delta-common","delta-pay","delta-player","delta-finance"):
        if stage/name/"target/classes" not in paths:
            raise RuntimeError("missing current reactor classes: "+name)
    return paths


# JUnit Platform, not a loop calling test methods. The original JUnit callbacks, extension and Spring context run.
# XML exists only in the private stage, then the same strict parser/sanitizer used by Surefire consumes it.
LAUNCHER = r'''package com.delta.admin;
import java.util.*;
import java.io.*;
import javax.xml.stream.*;
import org.junit.platform.engine.*;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.*;
import org.junit.platform.launcher.core.*;

public final class LifecyclePlatformMain implements TestExecutionListener {
    record Row(String name, String clazz, String tag, Throwable cause) {}
    final List<Row> rows = new ArrayList<>();
    boolean badContainer;
    public void executionSkipped(TestIdentifier id, String reason) {
        if (id.isTest()) record(id, "skipped", null); else badContainer = true;
    }
    public void executionFinished(TestIdentifier id, TestExecutionResult result) {
        boolean success = result.getStatus() == TestExecutionResult.Status.SUCCESSFUL;
        if (id.isTest()) record(id, success ? "" : result.getStatus()==TestExecutionResult.Status.ABORTED ?
            "skipped" : "error", result.getThrowable().orElse(null));
        else if (!success) badContainer = true;
    }
    void record(TestIdentifier id, String tag, Throwable cause) {
        var source = id.getSource().orElse(null);
        rows.add(source instanceof MethodSource m ? new Row(m.getMethodName(),m.getClassName(),tag,cause) :
            new Row("unknown","unknown",tag,cause));
    }
    static final String suite="com.delta.admin.OrderLifecycleMySqlIT";
    void report(String file) throws Exception {
        try(var stream=new FileOutputStream(file)){
            var x=XMLOutputFactory.newFactory().createXMLStreamWriter(stream,"UTF-8");
            x.writeStartElement("testsuite"); x.writeAttribute("name",suite);
            x.writeAttribute("tests",String.valueOf(rows.size()));x.writeAttribute("failures","0");
            for(String tag:List.of("error","skipped"))
                x.writeAttribute(tag.equals("error")?"errors":tag,""+rows.stream().filter(r->r.tag().equals(tag)).count());
            for(var row:rows){x.writeStartElement("testcase");x.writeAttribute("name",row.name());x.writeAttribute("classname",row.clazz());
                if(!row.tag().isEmpty()){x.writeStartElement(row.tag());
                    if(row.cause()!=null){x.writeAttribute("type",row.cause().getClass().getName());
                        var trace=new StringWriter();row.cause().printStackTrace(new PrintWriter(trace));x.writeCharacters(trace.toString());}
                    x.writeEndElement();}x.writeEndElement();}
            x.writeEndElement();x.writeEndDocument();x.flush();x.close();
        }
    }
    public static void main(String[] args) throws Exception {
        var request=LauncherDiscoveryRequestBuilder.request().selectors(DiscoverySelectors.selectClass(suite))
            .filters(EngineFilter.includeEngines("junit-jupiter"))
            .configurationParameter("junit.jupiter.execution.parallel.enabled","false").build();
        var runner=LauncherFactory.create();var listener=new LifecyclePlatformMain();
        runner.execute(request,listener);listener.report(args[0]);
        if(listener.badContainer || listener.rows.size()!=5 || listener.rows.stream().anyMatch(r->!r.tag().isEmpty()))
            System.exit(1);
    }
}'''


def runtime_sha(paths, stage, repo):
    manifest = hashlib.sha256()
    if len(paths) != len(set(paths)):
        raise RuntimeError("duplicate classpath entries")
    for p in paths:
        base = stage if p.is_relative_to(stage) else repo
        if not p.is_relative_to(base):
            raise RuntimeError("untrusted classpath")
        files = [p] if p.is_file() else sorted(f for f in p.rglob("*") if f.is_file())
        for f in files:
            if f.resolve(strict=True) != f or not f.is_relative_to(base):
                raise RuntimeError("redirected compiled file")
            manifest.update(f.relative_to(base).as_posix().encode()+b"\0"+bytes.fromhex(digest(f)))
    return manifest.hexdigest()


def pinned_runtime(g, args, temp, receipt, repo):
    # Receipt + exact compiled class files + ordered dependency JAR bytes, not a timestamp or a Maven target guess.
    receipt = receipt.resolve(strict=True)
    m = re.fullmatch(r"lifecycle-compile-([a-z0-9_]{6,40})\.json", receipt.name)
    if receipt.parent != temp or not m or receipt.stat().st_size > 65536:
        raise ValueError("expected an owned compile receipt directly inside --temp")
    info = json.loads(receipt.read_text("utf-8"))
    if (info.get("mavenGoal") != "test-compile" or info.get("compileExit") != 0
            or info.get("compileProcess",{}).get("exit") != 0 or not re.fullmatch("[0-9a-f]{64}",info.get("runtimeSha256",""))
            or info.get("settingsSha256") != digest(args.settings) or info.get("fixtureSha256") != digest(g.DATA)
            or info.get("sourceSha256") != g.stage_reactor(None)
            or info.get("junitSourceSha256") != hashlib.sha256(LAUNCHER.encode()).hexdigest()):
        raise RuntimeError("successful compile, source, launcher, settings or fixture proof mismatched; rebuild required")
    # Old receipts used the same runtime hash formula; accept only the known writer, never a guessed target.
    if info.get("cacheFormat") != 1 and info.get("driverSha256") != "4a967a84c536f14dfd5d7c5ea6b51cba5688a7db7e0474b918434ca0cd5ae5e5":
        raise RuntimeError("unknown compile receipt format")
    cache = temp/("lifecycle-runtime-"+m[1])
    if cache.resolve() != cache:
        raise RuntimeError("redirected runtime directory")
    def verify(stage):
        if stage.resolve(strict=True)!=stage or (stage/"compile.log").resolve(strict=True)!=stage/"compile.log":
            raise ValueError("redirected compile proof")
        paths=classpath_from_log(stage/"compile.log",stage,repo)
        if len(paths)!=info.get("classpathEntries") or runtime_sha(paths,stage,repo)!=info["runtimeSha256"]:
            raise RuntimeError("runtime/classpath bytes differ from compile receipt; rebuild required")
        return paths
    if not cache.exists():
        old = temp/("lifecycle-two-phase-"+m[1])
        if not old.is_dir():
            raise RuntimeError("compile receipt exists but compiled runtime is absent; one fresh compile required")
        paths=verify(old)
        with tempfile.TemporaryDirectory(prefix="lifecycle-seal-",dir=temp) as folder:
            pending=Path(folder)/"runtime"
            pending.mkdir()
            entries=[]
            for p in paths:
                if p.is_relative_to(old):
                    rel=p.relative_to(old)
                    shutil.copytree(p,pending/rel)
                    p=cache/rel
                entries.append(str(p))
            # Only compiled class trees are copied. Dependency JARs remain in the verified D: offline repo.
            (pending/"compile.log").write_text("[DEBUG]   (f) testPath = ["+", ".join(entries)+"]\n",
                                              "utf-8",newline="\n")
            pending.rename(cache)  # unique receipt, task mutex, no overwrite on Windows
    paths=verify(cache)
    print(f"Verified compile {receipt.name}: {len(paths)} entries; runtime={info['runtimeSha256']}; "
          f"cache={cache}",flush=True)
    return paths,info


def compile_runtime(g,args,temp,repo,mvn,jdk,memory):
    java=jdk/"bin/java.exe"
    home=mvn.parent.parent
    boots=list((home/"boot").glob("plexus-classworlds-*.jar"))
    if len(boots)!=1: raise RuntimeError("Maven 3 classworlds launcher not found")
    # The POM edit exists ONLY in the fresh build stage. Version comes from the project's JUnit BOM.
    with tempfile.TemporaryDirectory(prefix="lifecycle-two-phase-", dir=temp) as folder:
        stage = Path(folder).resolve()
        source = g.stage_reactor(stage)
        g.install_diagnostics(stage)
        admin = stage/"delta-admin"
        pom = admin/"pom.xml"
        original = pom.read_text("utf-8")
        if original.count("<dependencies>") != 1: raise RuntimeError("unexpected admin POM")
        pom.write_text(original.replace("<dependencies>", "<dependencies><dependency><groupId>org.junit.platform</groupId>"
                       "<artifactId>junit-platform-launcher</artifactId><scope>test</scope></dependency>"), "utf-8", newline="\n")
        (admin/"src/test/java/com/delta/admin/LifecyclePlatformMain.java").write_text(LAUNCHER,"utf-8",newline="\n")
        global_settings = stage/"global-settings.xml"
        global_settings.write_text("<settings/>\n","utf-8",newline="\n")
        base = [str(java),*vm_options("compile",stage),"-cp",str(boots[0]),"-Dclassworlds.conf="+str(home/"bin/m2.conf"),
                "-Dmaven.home="+str(home),"-Dmaven.multiModuleProjectDirectory="+str(stage),
                "org.codehaus.plexus.classworlds.launcher.Launcher","-o","-B","-ntp","-X","-Dstyle.color=never","-gs",str(global_settings),"-s",str(args.settings),
                "-Dmaven.repo.local="+str(repo),"-Dmaven.compiler.fork=false","-pl","delta-admin","-am","test-compile"]
        env = env_for(stage,jdk)
        log = stage/"compile.log"
        receipt = temp/("lifecycle-compile-"+stage.name.removeprefix("lifecycle-two-phase-")+".json")
        info = {"cacheFormat":1,"sourceSha256":source,"driverSha256":digest(Path(__file__)),"settingsSha256":digest(args.settings),
                "fixtureSha256":digest(g.DATA),"mavenGoal":"test-compile","memory":memory.copy(),"compileProcess":{},
                "junitSourceSha256":hashlib.sha256(LAUNCHER.encode("utf-8")).hexdigest()}
        try:
            rc = watch(base,env,stage,log,600,info["compileProcess"])
            info["compileExit"] = rc
            if rc: raise RuntimeError(f"offline test-compile exit {rc}; no database started")
            cp = classpath_from_log(log,stage,repo)
            # Seal exactly the runtime classpath and compiled outputs, not a timestamp from an old target.
            info.update(classpathEntries=len(cp),runtimeSha256=runtime_sha(cp,stage,repo))
            if g.stage_reactor(None)!=source or digest(g.DATA)!=info["fixtureSha256"]:
                raise RuntimeError("source or fixture changed during compile; no MySQL started")
        finally:
            receipt.write_text(json.dumps(info,indent=2)+"\n","utf-8",newline="\n")
        print("Maven exited, runtime manifest:",receipt,flush=True)
        cp,info=pinned_runtime(g,args,temp,receipt,repo)
    return receipt,cp,info


def run_low(g, args, temp):
    repo = args.maven_repo.resolve(strict=True)
    if args.reuse_compile:
        receipt=args.reuse_compile.resolve(strict=True)
        cp,info=pinned_runtime(g,args,temp,receipt,repo)
        if args.verify_compile_only:
            return
        memory=[]
    else:
        memory=[admit("compile")]
        receipt,cp,info=compile_runtime(g,args,temp,repo,args.maven.resolve(strict=True),args.jdk.resolve(strict=True),memory)
    jdk=args.jdk.resolve(strict=True)
    java=jdk/"bin/java.exe"
    with tempfile.TemporaryDirectory(prefix="lifecycle-junit-",dir=temp) as folder:
        stage=Path(folder).resolve()
        env=env_for(stage,jdk)
        memory.append(admit("before_mysql"))
        with g.observer_fixture(args.image,small=True) as f:
            db,port=g.prepare(f)
            auth,proof=g.observer_preflight(f,db,port,temp)
            f.prove()
            stats=g.checked(f.docker+["exec",f.cid,"cat","/sys/fs/cgroup/memory.stat"])
            anon=re.search(r"(?m)^anon (\d+)$",stats)
            memory.append(admit("before_junit",min(MYSQL_MIB,int(anon[1])>>20) if anon else 0))
            reports=stage/"reports"; reports.mkdir()
            # Argfile avoids Windows' process command-line limit; quote and use forward slashes.
            cpfile=stage/"classpath.args"
            cpfile.write_text('-cp\n"'+os.pathsep.join(p.as_posix() for p in cp)+'"\n',"utf-8",newline="\n")
            env.update(LIFECYCLE_QA_OWNER=f.owner,LIFECYCLE_QA_PORT=port,LIFECYCLE_QA_AUTH=auth,LIFECYCLE_DIAG_DIR=str(stage))
            agent=[p for p in cp if p.name.startswith("byte-buddy-agent-") and p.suffix==".jar"]
            if len(agent)!=1: raise RuntimeError("require resolved Byte Buddy premain agent; no self-attach helper")
            cmd=[str(java),*vm_options("junit",stage),"-ea","-javaagent:"+str(agent[0]),"@"+str(cpfile),
                 "com.delta.admin.LifecyclePlatformMain",str(reports/f"TEST-{g.SUITE}.xml")]
            junit_process = {}
            rc=watch(cmd,env,stage,None,150,junit_process)
            names,failures,complete=g.read_cases(reports,stage)
            receipts=f.sql("SELECT method FROM lifecycle_qa_case ORDER BY method",db).splitlines()
            audit=g.audited(f,db)
            passed=rc==0 and complete and len(receipts)==len(g.CASES) and set(receipts)==g.CASES
            evidence={**info,"memory":memory,"mode":"two-phase","compileReceipt":str(receipt),"fixtureProbe":proof,
                      "junitExit":rc,"junitProcess":junit_process,"mysql":proof["mysql"],"executedCases":names,"failures":failures,
                      "mysqlSuccessReceipts":[n if n in g.CASES else "<unexpected>" for n in receipts],
                      "suitePassed":passed,"financialAudit":audit,"passed":passed and audit["passed"]}
            path=temp/("lifecycle-evidence-"+f.owner+".json")
            path.write_text(json.dumps(evidence,indent=2)+"\n","utf-8",newline="\n")
            print(f"JUnit exit={rc}, receipts={len(receipts)}/5, financial audit={audit['passed']}; {path}",flush=True)
            if not evidence["passed"]: raise RuntimeError("two-phase gate failed")
