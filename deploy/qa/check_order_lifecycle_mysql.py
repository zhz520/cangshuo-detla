"""Isolated order-lifecycle gate. Default: prepare/remove only. --run is reserved for the integrating caller."""
import argparse
from contextlib import contextmanager, ExitStack
from concurrent.futures import ThreadPoolExecutor
import time
import uuid
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET

from check_fixture_suites import verified_count
from check_mysql84_schema import ROOT, IMAGE, LABEL, Fixture, checked, docker_cli, local_image_id, run, schema
import financial_reconciliation  # check_mysql84_schema exposes the repository's migration directory

DATA = ROOT / "delta-game/delta-admin/src/test/resources/order-lifecycle-mysql.sql"
SUITE = "com.delta.admin.OrderLifecycleMySqlIT"
CASES = {
    "refundCommitsFirstAndAcceptWritesOnlyItsDenial", "acceptCommitsFirstAndRefundSeesAcceptedOrder",
    "dueOrderWithRefundHasNoConfirmationSideEffects", "rejectionAndConcurrentRetrySettleConfirmedUnsettledOrderOnce",
    "complaintRefundRejectionConfirmsAndPostsOnePendingShare",
}
TASK_TEMP = Path(r"D:\CodexData\temp\order-lifecycle-hardening-1340") if os.name == "nt" else None


VOLUME_OWNER = "delta.qa.order-lifecycle-volume-owner"


@contextmanager
def owned_volume(docker, owner):
    if not re.fullmatch("[a-f0-9]{32}", owner):
        raise ValueError("invalid run nonce")
    name = "delta-lifecycle-" + owner
    def listed():
        return checked(docker + ["volume", "ls", "-q", "--filter", "name=^"+name+"$"]).splitlines()
    def prove():
        result = checked(docker + ["volume", "inspect", "--format", '{{.Name}} {{.Driver}} {{.Scope}} '
                         '{{index .Labels "' + VOLUME_OWNER + '"}} {{len .Options}}', name])
        if result != f"{name} local local {owner} 0":
            raise RuntimeError("volume identity/label/driver mismatch; refusing access or cleanup")
    if listed():
        raise RuntimeError("volume already exists; refusing to reuse or remove")
    if checked(docker + ["volume", "create", "--driver", "local", "--label", f"{VOLUME_OWNER}={owner}",name]) != name:
        raise RuntimeError("volume creation not proven")
    try:
        prove()
        yield name
    finally:
        prove()
        if checked(docker + ["ps", "-aq", "--filter", "volume="+name]):
            raise RuntimeError("owned volume still referenced; refusing removal")
        checked(docker + ["volume","rm",name])  # exact name, non-forced; never prune or enumerate-and-delete
        if listed():
            raise RuntimeError("owned volume not removed")
        print("removed owned MySQL volume:", name, flush=True)


@contextmanager
def observer_fixture(image, *, small=False):
    # The general schema gate intentionally disables performance_schema. Don't change other suites.
    docker = docker_cli()
    ident = local_image_id(docker, image)
    owner = uuid.uuid4().hex
    with owned_volume(docker, owner) as volume:
        mib = 448 if small else 768
        tuning = ["--table-open-cache=128", "--table-definition-cache=400", "--temptable-max-ram=16M",
                  "--performance-schema-digests-size=100", "--performance-schema-events-statements-history-long-size=0"] if small else []
        f = Fixture(docker, checked(docker + ["create", "--pull=never", "--label", f"{LABEL}={owner}",
                    "--cpus=1", f"--memory={mib}m", f"--memory-swap={mib}m", "--pids-limit=128",
                    "--publish", "127.0.0.1::3306", "--mount", f"type=volume,source={volume},target=/var/lib/mysql,volume-nocopy",
                    "--tmpfs", "/tmp:rw,nosuid,nodev,size=32m", "-e", "MYSQL_ALLOW_EMPTY_PASSWORD=yes",
                    "-e", "MYSQL_ROOT_HOST=localhost", ident, "mysqld", "--performance-schema=ON",
                    f"--innodb-buffer-pool-size={32 if small else 64}M", *tuning, "--innodb-redo-log-capacity=32M", "--max-connections=12",
                    "--mysqlx=OFF", "--skip-log-bin"]), owner)
        try:
            f.prove()
            limits = checked(docker + ["inspect", "--format", "{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}} "
                             "{{.HostConfig.MemorySwap}} {{.HostConfig.PidsLimit}}", f.cid])
            if limits != f"1000000000 {mib << 20} {mib << 20} 128":
                raise RuntimeError("unexpected limits on owned observer container")
            mounted = checked(docker + ["inspect", "--format", '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Type}} {{.Name}} {{.RW}}{{end}}{{end}}', f.cid])
            if mounted != f"volume {volume} true":
                raise RuntimeError("unproven data mount; refusing to start")
            checked(docker + ["start", f.cid])
            for _ in range(90):
                if run(docker + ["exec", f.cid, "mysqladmin", "--no-defaults", "--protocol=TCP", "-h127.0.0.1",
                                 "ping"]).returncode == 0:
                    break
                state = checked(docker + ["inspect", "--format", "{{.State.Status}} {{.State.ExitCode}} {{.State.OOMKilled}}", f.cid])
                if state.startswith(("exited ", "dead ")):
                    raise RuntimeError("owned MySQL ended during startup (status/exit/OOMKilled): " + state)
                time.sleep(1)
            else:
                raise RuntimeError("owned MySQL did not become ready within 90 probes")
            if f.sql("SELECT CONCAT(SUBSTRING_INDEX(VERSION(),'-',1),':',@@performance_schema)") != image.split(":")[1]+":1":
                raise RuntimeError("wrong MySQL runtime/version or lock instrumentation unavailable")
            print(f"owned MySQL {image}, performance_schema=ON, id={f.cid}", flush=True)
            yield f
        finally:
            f.prove()
            checked(docker + ["rm", "-f", f.cid])
            if checked(docker + ["ps", "-aq", "--no-trunc", "--filter", f"id={f.cid}"]):
                raise RuntimeError("owned observer container still exists")
            print("removed owned container:", f.cid, flush=True)


def prepare(f):
    db = f.create_schema()
    f.sql(schema.render(), db, stage="canonical install")
    install_fixture_sql(f, db)
    port = checked(f.docker + ["port", f.cid, "3306/tcp"])
    match = re.fullmatch(r"127\.0\.0\.1:([1-9][0-9]{0,4})", port)
    if not match or int(match[1]) > 65535:
        raise RuntimeError("expected one owned loopback port")
    if f.sql("SELECT COUNT(*) FROM payment WHERE status='PAID'", db) != "6":
        raise RuntimeError("missing synthetic payments")
    print("Prepared 6 paid synthetic orders in a fresh canonical catalog.", flush=True)
    return db, match[1]


def stage_reactor(stage):
    # Concurrent agents use this worktree. Do not race their Maven targets, read application configs
    # or copy historical tests. The minimal Spring context requires no production property sources.
    backend = ROOT / "delta-game"
    files = [backend / "pom.xml", *backend.glob("delta-*/pom.xml")]
    for module in backend.glob("delta-*"):
        files.extend((module / "src/main/java").rglob("*.java"))
    test_root = backend / "delta-admin/src/test/java/com/delta/admin"
    files += [test_root / "OrderLifecycleMySqlIT.java", test_root / "tenant/LocalScheduledFixture.java"]
    digest = hashlib.sha256()
    for file in sorted(files):
        rel = file.relative_to(backend)
        content = file.read_bytes()
        if stage is not None:  # None re-hashes current inputs without writing a second snapshot
            dest = stage / rel
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(content)
        digest.update(rel.as_posix().encode() + b"\0" + hashlib.sha256(content).digest())
    return digest.hexdigest()


def audited(f, db):
    def query(name, sql):
        value = f.sql(sql, db, stage=name)
        if not re.fullmatch(r"\d+", value):  # reject missing/multiple rows, not just nonzero counts
            raise ValueError("expected one count")
        return value
    report = financial_reconciliation.audit(f.cid, db, runner=query)
    if len({r["name"] for r in report["checks"]}) != 12 or len(report["checks"]) != 12:
        raise RuntimeError("incomplete authoritative financial audit")
    return report


def controlled_settings(path, temp=None):
    path = path.resolve(strict=True)
    roots = (ROOT, temp or TASK_TEMP or Path(tempfile.gettempdir()).resolve())
    if not any(path.is_relative_to(r) for r in roots) or path.suffix.lower() != ".xml":
        raise ValueError("settings must be a controlled XML in the worktree or task temp")
    if path.stat().st_size > 65536:
        raise ValueError("oversized settings file")
    raw = path.read_text("utf-8-sig")
    if re.search(r"<!\s*(?:DOCTYPE|ENTITY)", raw, re.I):
        raise ValueError("no DTD/entities in offline settings")
    root = ET.fromstring(raw)
    allowed = set(("settings mirrors mirror id name url mirrorOf mirrorOfLayouts layout blocked "
                   "profiles profile activeProfiles activeProfile repositories repository pluginRepositories "
                   "pluginRepository releases snapshots enabled updatePolicy checksumPolicy offline").split())
    if root.tag.split("}")[-1] != "settings" or any(e.tag.split("}")[-1] not in allowed for e in root.iter()):
        raise ValueError("only credential-free offline repository/mirror profiles are allowed")
    if any(re.search(r"\$\{|://[^/\s]*@|[?#]", e.text or "") for e in root.iter() if e.tag.split("}")[-1] == "url"):
        raise ValueError("unsafe repository URL in settings")
    return path


def normalized_case(raw):
    for name in CASES:
        if raw in (name, name + "(TestInfo)"):
            return name
    return "<unexpected>"  # never omit an unexpected testcase


def sql_summary(message, code=None, state=None):
    # Never serialize the exception message, SQL, generated DB name, bound values or arbitrary identifiers.
    out = {"sqlState": state, "vendorCode": code}
    contract = ROOT / "delta-game/delta-admin/src/main/resources/db/mysql-schema.tsv"
    known = {"waiting", "lifecycle_qa_wait", "lifecycle_qa_case", "innodb_trx", "trx_state"}
    for line in contract.read_text("utf-8").splitlines():
        fields = line.split("\t")
        if fields[0] == "C":
            known.update(fields[1:3])
    for key, regex in (("missingColumn", r"Unknown column '([\w.]+)'"),
                       ("missingTable", r"Table '([\w.]+)' doesn't exist")):
        match = re.search(regex, message)
        if match:
            obj = match[1].split(".")[-1].lower()
            out[key] = obj if obj in known else "<unlisted>"
    allowed_frames = {"OrderLifecycleMySqlIT", "OrderServiceImpl", "OrderRefundWorkflowService",
                      "OrderAutoCompleteTask", "ScheduledFulfillment", "OrderLifecycleGuard", "OrderAcceptanceRefund",
                      "SettlementEventListener", "PendingIncomeReleaseTask", "RefundDecisionPolicy"}
    frames = re.findall(r"(?m)^\s*(?:at\s+)?com\.delta\.[\w.$]+\((\w+)\.java:(\d{1,6})\)\s*$", message)
    reasons = {"LOSER_FAILED_BEFORE_WAIT", "LOSER_COMPLETED_BEFORE_WAIT",
               "OBSERVER_WAIT_TIMEOUT", "OBSERVER_INTERRUPTED", "OBSERVER_SQL_FAILED"}
    tag = re.search(r"(?m)^(?:Caused by: )?java\.lang\.AssertionError: ([A-Z_]+)\s*$", message)
    if tag and tag[1] in reasons:
        out["observerOutcome"] = tag[1]
    # The raw message might carry SQL or bound values; retain only an allowlisted cause type.
    causes = re.findall(r"(?m)^Caused by: ([a-zA-Z_][\w.$]+)(?::|$)", message)
    safe_causes = {"java.sql.SQLException", "java.sql.SQLSyntaxErrorException", "java.sql.SQLTimeoutException",
                   "java.sql.SQLTransactionRollbackException", "org.springframework.jdbc.BadSqlGrammarException",
                   "org.springframework.dao.DeadlockLoserDataAccessException", "org.springframework.dao.CannotAcquireLockException",
                   "com.delta.common.exception.BusinessException", "java.lang.AssertionError", "org.opentest4j.AssertionFailedError"}
    if causes:
        out["causes"] = list(dict.fromkeys(c if c in safe_causes else "<other>" for c in causes))[:5]
    out["calls"] = list(dict.fromkeys(f"{c}.java:{n}" for c, n in frames if c in allowed_frames))[:4]
    return out


def install_diagnostics(stage):
    # The temp reactor contains this one suite. Observe real SQLException getters rather than guessing
    # vendor codes from a translated Spring exception. No exception messages go in this sidecar.
    src = stage / "delta-admin/src/test"
    (src / "java/com/delta/admin/FixtureSqlDiagnostics.java").write_text("""package com.delta.admin;
import java.nio.file.*;
import java.sql.SQLException;
import org.junit.jupiter.api.extension.*;
public final class FixtureSqlDiagnostics implements TestWatcher {
    @Override public void testFailed(ExtensionContext c, Throwable failure) {
        if (!c.getRequiredTestClass().getName().equals("com.delta.admin.OrderLifecycleMySqlIT")) return;
        for (Throwable e=failure; e!=null; e=e.getCause()) {
            if (e instanceof SQLException sql) {
                String s=sql.getSQLState();
                String name=c.getRequiredTestMethod().getName();
                try {
                    Files.writeString(Path.of(System.getenv("LIFECYCLE_DIAG_DIR"), "jdbc-"+name),
                        ((s!=null && s.matches("[A-Z0-9]{5}")) ? s : "-")+" "+sql.getErrorCode());
                } catch (java.io.IOException ignored) { /* never replace the real failure */ }
                return;
            }
        }
    }
}
""", encoding="utf-8", newline="\n")
    r = src / "resources"
    spi = r / "META-INF/services/org.junit.jupiter.api.extension.Extension"
    spi.parent.mkdir(parents=True)
    spi.write_text("com.delta.admin.FixtureSqlDiagnostics\n", encoding="utf-8", newline="\n")
    (r / "junit-platform.properties").write_text("junit.jupiter.extensions.autodetection.enabled=true\n",
                                                 encoding="utf-8", newline="\n")


def read_cases(reports, stage):
    xml = reports / f"TEST-{SUITE}.xml"
    names, failures = [], {}
    if not xml.is_file():
        return names, failures, False
    root = ET.parse(xml).getroot()
    for case in root.findall("testcase"):
        name = normalized_case(case.get("name")) if case.get("classname") == SUITE else "<unexpected>"
        names.append(name)
        for tag in ("error", "failure", "skipped"):
            event = case.find(tag)
            if event is None:
                continue
            state = code = None
            diag = stage / ("jdbc-" + name) if name in CASES else None
            if diag and diag.is_file():
                m = re.fullmatch(r"([A-Z0-9]{5}|-) (-?\d{1,10})", diag.read_text("ascii"))
                if m:
                    state, code = (None if m[1] == "-" else m[1]), int(m[2])
            kinds = {"org.springframework.jdbc.BadSqlGrammarException", "java.sql.SQLException",
                     "org.opentest4j.AssertionFailedError", "java.lang.AssertionError", "java.lang.IllegalStateException",
                     "java.util.concurrent.ExecutionException", "java.util.concurrent.TimeoutException"}
            kind = event.get("type")
            failures[name] = {"outcome": tag, "type": kind if kind in kinds else "<other>",
                              **sql_summary(event.text or "", code, state)}
    complete = len(names) == len(CASES) and set(names) == CASES and not failures
    if complete:
        try:
            complete = verified_count(reports, SUITE) == len(CASES)
        except (ValueError, TypeError):
            complete = False
    return names, failures, complete


def mysql_diagnostic(stderr):
    m = re.search(r"ERROR (\d{1,5}) \(([A-Z0-9]{5})\)", stderr)
    return sql_summary(stderr, int(m[1]) if m else None, m[2] if m else None)


def install_fixture_sql(f, db):
    # Use the same owned-socket transport as schema.render(); retain allowlisted native errors for the test SQL.
    if db not in f.names:
        raise RuntimeError("unowned fixture catalog")
    f.prove()
    run = subprocess.run(f.docker + ["exec", "-i", f.cid, "mysql", "--no-defaults", "--protocol=SOCKET",
                         "-uroot", "--default-character-set=utf8mb4", "-BN", db],
                         input=DATA.read_text("utf-8"), text=True, encoding="utf-8", errors="replace",
                         capture_output=True, timeout=90)
    if run.returncode:
        info = mysql_diagnostic(run.stderr)
        line = re.search(r" at line (\d{1,6})", run.stderr)
        info["calls"] = [DATA.name + (":" + line[1] if line else "")]
        raise RuntimeError("fixture SQL: " + json.dumps(info))


def observer_preflight(f, db, port, temp):
    import pymysql  # no JVM; three independent, persistent loopback sessions
    if db not in f.names or not re.fullmatch(r"127\.0\.0\.1:" + str(int(port)), checked(f.docker + ["port", f.cid, "3306/tcp"])):
        raise RuntimeError("unowned observer catalog or listener")
    auth = secrets.token_hex(32)
    grant = db.replace("_", "\\_")
    f.sql(f"CREATE USER 'lifecycle_qa'@'%' IDENTIFIED BY '{auth}';"
          f"GRANT SELECT,INSERT,UPDATE,DELETE ON `{grant}`.* TO 'lifecycle_qa'@'%';"
          f"GRANT EXECUTE ON FUNCTION `{db}`.lifecycle_qa_wait_count TO 'lifecycle_qa'@'%'")
    def scalar(c, sql, args=()):
        with c.cursor() as cursor:
            cursor.execute(sql, args)
            return cursor.fetchone()[0]
    path = temp / ("lifecycle-observer-" + f.owner + ".json")
    proof = {"passed": False, "container": f.cid, "catalog": db, "mysql": f.sql("SELECT VERSION()"), "samples": []}
    try:
        with ExitStack() as stack:
            h, w, o = [stack.enter_context(pymysql.connect(host="127.0.0.1", port=int(port), database=db,
                        user="lifecycle_qa", password=auth, autocommit=True, connect_timeout=5,
                        read_timeout=20, write_timeout=5)) for _ in range(3)]
            hi, wi, oi = [scalar(c, "SELECT CONNECTION_ID()") for c in (h, w, o)]
            if len({hi, wi, oi}) != 3 or scalar(o, "SELECT DATABASE()") != db:
                raise RuntimeError("observer sessions are not independent")
            proof["sessions"] = {"holder": hi, "waiter": wi, "observer": oi}
            edge = lambda a,b,k: scalar(o, "SELECT lifecycle_qa_wait_count(%s,%s,%s)", (a,b,k))
            order = 9201
            lock = "SELECT id FROM `order` WHERE id=%s FOR UPDATE"
            h.begin()
            if scalar(h, lock, (order,)) != order or edge(hi,wi,order) != 0:
                raise RuntimeError("preflight invalid initial state")
            proof["samples"].append(0)
            with ThreadPoolExecutor(1) as pool:
                def contender():
                    w.begin()
                    try:
                        return scalar(w, lock, (order,))
                    finally:
                        w.rollback()
                job = pool.submit(contender)
                try:
                    until = time.monotonic() + 8
                    while edge(hi,wi,order) != 1:
                        if job.done():
                            job.result()  # preserve a worker SQL exception
                            raise RuntimeError("loser_completed_without_wait")
                        if time.monotonic() >= until:
                            raise RuntimeError("observer_wait_timeout")
                        time.sleep(.04)
                    proof["samples"].append(1)
                    if edge(wi,hi,order) != 0 or edge(hi,oi,order) != 0 or edge(hi,wi,order+1) != 0:
                        raise RuntimeError("unrelated lock pair or row counted")
                    proof["negativeControls"] = ["reversedPair", "otherSession", "otherOrder"]
                finally:
                    h.rollback()
                if job.result(timeout=10) != order or edge(hi,wi,order) != 0:
                    raise RuntimeError("preflight did not drain")
            proof["samples"].append(0)
            proof["passed"] = True
    except Exception as error:
        proof["errorType"] = type(error).__name__
        if error.args and isinstance(error.args[0], int):
            proof.update(sql_summary(str(error), error.args[0]))
        elif str(error) in ("loser_completed_without_wait","observer_wait_timeout","preflight did not drain",
                            "preflight invalid initial state","unrelated lock pair or row counted"):
            proof["stage"] = str(error)
        raise RuntimeError(f"three-session lock preflight failed; evidence={path}") from None
    finally:
        path.write_text(json.dumps(proof, indent=2)+"\n", encoding="utf-8", newline="\n")
    print(f"observer 0 -> 1 -> 0; three distinct connections, three negative controls; evidence={path}", flush=True)
    return auth, proof


def run_suite(f, db, port, args, temp, auth, probe):
    repo = args.maven_repo.resolve(strict=True)
    mvn = args.maven.resolve(strict=True)
    jdk = args.jdk.resolve(strict=True)
    if not (jdk / "bin" / ("javac.exe" if os.name == "nt" else "javac")).is_file():
        raise RuntimeError("JDK missing")
    if os.name == "nt" and any(path.drive.upper() != "D:" for path in (repo, mvn, jdk, temp, ROOT)):
        raise RuntimeError("Windows gate requires D: toolchain/cache/worktree/temp")
    path = temp / ("lifecycle-evidence-" + f.owner + ".json")
    with tempfile.TemporaryDirectory(prefix="lifecycle-", dir=temp) as folder:
        stage = Path(folder)
        source_sha = stage_reactor(stage)
        install_diagnostics(stage)
        cmd = [str(mvn), "-o", "-B", "-ntp", "-s", str(args.settings),
               "-f", str(stage / "pom.xml"), "-Dmaven.repo.local=" + str(repo), "-pl", "delta-admin", "-am",
               "-Dtest=OrderLifecycleMySqlIT", "-Dsurefire.failIfNoSpecifiedTests=false", "-DforkCount=0", "test"]
        env = {k: v for k, v in os.environ.items() if k.upper() in
               {"SYSTEMROOT", "COMSPEC", "WINDIR", "PATH", "PATHEXT", "SYSTEMDRIVE"}}
        env.update(JAVA_HOME=str(jdk), PATH=str(jdk / "bin") + os.pathsep + os.environ["PATH"],
                   TEMP=str(stage), TMP=str(stage), TMPDIR=str(stage), MAVEN_SKIP_RC="1",
                   MAVEN_OPTS=f'-Xmx576m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -Duser.timezone=UTC '
                              f'-Dfile.encoding=UTF-8 "-Duser.home={stage}" "-Djava.io.tmpdir={stage}" '
                              f'"-XX:ErrorFile={stage}/hs_err_pid%p.log"',
                   LIFECYCLE_DIAG_DIR=str(stage), LIFECYCLE_QA_OWNER=f.owner, LIFECYCLE_QA_PORT=port, LIFECYCLE_QA_AUTH=auth)
        # No external connection settings, remote downloads, forked test JVM, or raw output in evidence.
        f.prove()
        run = subprocess.run(cmd, cwd=stage, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                             text=True, encoding="utf-8", errors="replace", timeout=600)
        reports = stage / "delta-admin/target/surefire-reports"
        names, failures, complete = read_cases(reports, stage)
        receipts = f.sql("SELECT method FROM lifecycle_qa_case ORDER BY method", db).splitlines()
        green = (run.returncode == 0 and complete and set(receipts) == CASES
                 and len(receipts) == len(CASES))
        audit = audited(f, db)
        evidence = {"fixtureProbe": probe, "sourceSha256": source_sha, "fixtureSha256": hashlib.sha256(DATA.read_bytes()).hexdigest(),
                    "mysql": f.sql("SELECT VERSION()"), "mavenTestCommand": cmd,
                    "mavenExit": run.returncode, "expectedCases": sorted(CASES), "executedCases": names,
                    "failures": failures, "mysqlSuccessReceipts": [r if r in CASES else "<unexpected>" for r in receipts], "suitePassed": green,
                    "financialAudit": audit, "passed": green and audit["passed"]}
        path.write_text(json.dumps(evidence, ensure_ascii=False, indent=2) + "\n", encoding="utf-8", newline="\n")
        print(f"Suite: {len(receipts)}/{len(CASES)} receipts, maven exit={run.returncode}; "
              f"audit: 12 checks, violations={audit['totalViolations']}, passed={audit['passed']}; evidence={path}")
        if not evidence["passed"]:
            raise RuntimeError("order lifecycle gate failed; see counts and error types in evidence")


@contextmanager
def serial_gate(check_memory):
    if os.name != "nt":
        yield
        return
    import ctypes
    from ctypes import wintypes
    kernel = ctypes.WinDLL("kernel32", use_last_error=True)
    kernel.CreateMutexW.argtypes = (ctypes.c_void_p, wintypes.BOOL, wintypes.LPCWSTR)
    kernel.CreateMutexW.restype = wintypes.HANDLE
    kernel.CloseHandle.argtypes = (wintypes.HANDLE,)
    handle = kernel.CreateMutexW(None, False, r"Local\DeltaOrderLifecycleMySqlGate")
    already_running = ctypes.get_last_error() == 183
    if not handle:
        raise ctypes.WinError(ctypes.get_last_error())
    try:
        if already_running:
            raise RuntimeError("another lifecycle gate is active; no container or build started")
        if check_memory:
            class Memory(ctypes.Structure):
                _fields_ = [("length", wintypes.DWORD), ("load", wintypes.DWORD)] + [
                    (name, ctypes.c_ulonglong) for name in ("total_phys", "avail_phys", "total_commit",
                        "avail_commit", "total_virtual", "avail_virtual", "extended")]
            state = Memory()
            state.length = ctypes.sizeof(state)
            if not kernel.GlobalMemoryStatusEx(ctypes.byref(state)):
                raise ctypes.WinError(ctypes.get_last_error())
            if state.avail_phys < 2 * 2**30 or state.avail_commit < 3 * 2**30:
                raise RuntimeError("gate deferred: require 2 GiB available RAM and 3 GiB commit; nothing started")
        yield
    finally:
        kernel.CloseHandle(handle)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", default="mysql:8.4.11" if TASK_TEMP else IMAGE, help="cached mysql:8.4.<patch>; never pulled")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--prepare-only", action="store_true", help="default: no Maven, business calls or audit")
    mode.add_argument("--observer-only", action="store_true", help="three-connection lock preflight; no Maven/JVM")
    mode.add_argument("--two-phase", action="store_true", help="serial offline Maven test-compile, then smaller MySQL + one JUnit JVM")
    mode.add_argument("--memory-plan", action="store_true", help="show Windows memory budgets only; no JVM or Docker")
    mode.add_argument("--run", action="store_true", help="explicit integration run against a new owned database")
    parser.add_argument("--temp",type=Path,default=Path(os.environ.get("QA_TEMP") or TASK_TEMP or tempfile.gettempdir()),
                        help="task-owned temp root (--temp > QA_TEMP > default; Windows: D:)")
    parser.add_argument("--reuse-compile",type=Path,help="verified compile receipt under --temp; never silently rebuild")
    parser.add_argument("--verify-compile-only",action="store_true",help="verify/pin compiled runtime only; no JVM or Docker")
    parser.add_argument("--maven", type=Path, default=Path("D:/CodexData/tools/maven-3.9.9/apache-maven-3.9.9/bin/mvn.cmd") if TASK_TEMP else None)
    parser.add_argument("--maven-repo", type=Path, default=Path("D:/CodexData/cache/maven-cangshuo-detla") if TASK_TEMP else None)
    parser.add_argument("--jdk", type=Path, default=Path("D:/CodexData/tools/jdk17/jdk-17.0.21+9") if TASK_TEMP else None)
    parser.add_argument("--settings", type=Path, default=ROOT / "delta-game/.mvn/ci-settings.xml",
                        help="credential-free offline repository/mirror settings inside worktree or task temp")
    args = parser.parse_args()
    if args.verify_compile_only and (not args.reuse_compile or args.run or args.observer_only or args.memory_plan or args.prepare_only or args.two_phase):
        parser.error("--verify-compile-only requires just --reuse-compile plus path/settings options")
    if args.reuse_compile and not (args.two_phase or args.verify_compile_only):
        parser.error("--reuse-compile requires --two-phase or --verify-compile-only")
    if args.memory_plan:
        from order_lifecycle_low_memory import available_mib, budget
        sample = available_mib()
        for phase in ("compile", "before_mysql"):
            print(json.dumps(budget(phase, sample)))
        return
    temp=args.temp.resolve()
    if os.name=="nt" and (temp.drive.upper()!="D:" or temp==Path(temp.anchor)):
        parser.error("expected a task temp directory on D:")
    temp.mkdir(exist_ok=True,parents=True)
    if args.run or args.two_phase or args.verify_compile_only:
        args.settings = controlled_settings(args.settings,temp)
        for tool in (args.maven_repo,args.jdk,args.maven):
            if tool is None or (os.name=="nt" and tool.resolve().drive.upper()!="D:"):
                parser.error("explicit D: offline toolchain/cache paths required")
    if args.two_phase or args.verify_compile_only:
        import sys
        from order_lifecycle_low_memory import run_low
        with serial_gate(False):  # same exclusive mutex; run_low checks its separate budgets at each phase
            run_low(sys.modules[__name__], args, temp)
        return
    with serial_gate(args.run), observer_fixture(args.image) as fixture:
        db, port = prepare(fixture)
        if args.run or args.observer_only:
            auth, proof = observer_preflight(fixture, db, port, temp)
            if args.run:
                run_suite(fixture, db, port, args, temp, auth, proof)


if __name__ == "__main__":
    main()
