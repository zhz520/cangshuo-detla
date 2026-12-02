"""Run the public HTTP/privacy tests on two synthetic tenants in an owned ephemeral MySQL 8.4 fixture."""
import argparse
import os
from pathlib import Path
import re
import secrets
import subprocess

from check_mysql84_schema import ROOT, checked, new_fixture


def verify(image, maven, repository):
    with new_fixture(image) as f:
        port = checked(f.docker + ["port", f.cid, "3306/tcp"])
        match = re.fullmatch(r"127[.]0[.]0[.]1:(\d+)", port)
        if not match:
            raise RuntimeError("expected a loopback-only fixture")
        password = secrets.token_hex(24)
        f.sql(f"CREATE USER 'home_fixture'@'%' IDENTIFIED BY '{password}'")
        for db in ("home_qa_a", "home_qa_b"):
            f.sql(f"CREATE DATABASE `{db}` CHARACTER SET utf8mb4; "
                  f"GRANT CREATE,SELECT,INSERT,UPDATE,DELETE ON `{db}`.* TO 'home_fixture'@'%'")
        env = {**os.environ, "PUBLIC_HOME_MYSQL": "1", "TEST_MYSQL_HOST": "127.0.0.1", "TEST_MYSQL_PORT": match[1],
               "TEST_MYSQL_USER": "home_fixture", "TEST_MYSQL_PASSWORD": password}
        command = [str(maven), "-o", f"-Dmaven.repo.local={repository}", "-pl", "delta-admin", "-am",
                   "-Dsurefire.failIfNoSpecifiedTests=false", "-Dtest=PublicUserHomeIntegrationTest", "test"]
        print("Running:", subprocess.list2cmdline(command), flush=True)
        subprocess.run(command, cwd=ROOT / "delta-game", env=env, check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--image", required=True)
    parser.add_argument("--maven", required=True, type=Path)
    parser.add_argument("--repository", required=True, type=Path)
    args = parser.parse_args()
    verify(args.image, args.maven.resolve(strict=True), args.repository.resolve(strict=True))
