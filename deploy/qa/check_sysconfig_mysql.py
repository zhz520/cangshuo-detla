"""Exercise the data repair on a new disposable CI MySQL database; never accept production connection details."""
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "deploy/migration"))
from sys_config_standard import render_apply, render_audit, standard


def main():
    container = os.environ["MYSQL_CONTAINER_ID"]
    assert os.environ.get("GITHUB_ACTIONS") == "true" and re.fullmatch("[a-f0-9]{12,64}", container)
    name = "ci_standard_config_1451"
    cmd = ["docker", "exec", "-i", container, "mysql", "--default-character-set=utf8mb4",
           "--batch", "--raw", "--skip-column-names", "-uroot"]
    def sql(query, *, select=True, fail=False):
        p = subprocess.run(cmd + ([name] if select else []), input=query.encode("utf8"), capture_output=True)
        if fail:
            assert p.returncode != 0 and b"Duplicate entry" in p.stderr, "financial precondition must block"
        elif p.returncode:
            raise RuntimeError(p.stderr.decode("utf8", "replace"))
        return p.stdout.decode().strip()
    sql("CREATE DATABASE " + name + " CHARACTER SET utf8mb4", select=False)
    sql("""CREATE TABLE sys_config(id BIGINT PRIMARY KEY AUTO_INCREMENT,config_key VARCHAR(128) NOT NULL UNIQUE,
           config_value TEXT, config_name VARCHAR(96), value_type VARCHAR(32), config_group VARCHAR(96), remark TEXT) ENGINE=InnoDB;
           CREATE TABLE `order` (id BIGINT PRIMARY KEY, commission_rate DECIMAL(6,4), settled INT) ENGINE=InnoDB;
           INSERT INTO sys_config(config_key,config_value,config_group) VALUES
            ('site_name','隔离租户品牌','基础配置'),('site_admin_title','自定义后台','基础配置'),
            ('sms.aliyun.access_key_secret','fixture-only',NULL),('customer.other',NULL,NULL);
           INSERT INTO `order` VALUES(1,NULL,0);""")
    patch = render_apply(name)
    sql(patch, fail=True)
    assert sql("SELECT COUNT(*) FROM sys_config") == "4"
    sql("UPDATE `order` SET commission_rate=0.1 WHERE id=1")
    sql(patch)
    after = sql("SELECT config_key,HEX(config_value),HEX(config_group),HEX(config_name) FROM sys_config ORDER BY id")
    sql(patch)
    assert sql("SELECT config_key,HEX(config_value),HEX(config_group),HEX(config_name) FROM sys_config ORDER BY id") == after
    assert sql("SELECT CONCAT(config_name,':',config_value) FROM sys_config WHERE config_key='site_name' AND config_group='站点配置'") == "平台名称:隔离租户品牌"
    assert sql("SELECT COUNT(*) FROM sys_config WHERE config_key='site_admin_title' AND config_value='自定义后台' AND config_group='站点配置' AND config_name IS NOT NULL") == "1"
    assert sql("SELECT config_value FROM sys_config WHERE config_key='sms.aliyun.access_key_secret'") == "fixture-only"
    assert sql("SELECT COUNT(*) FROM sys_config WHERE config_key='customer.other' AND config_group IS NULL AND config_value IS NULL") == "1"
    assert sql(render_audit()) == name + "\t0" and len(standard()) >= 24
    print("MySQL 8.4: fail-closed financial guard, tenant values, neutral seeds and repeat execution verified")


if __name__ == "__main__":
    main()
