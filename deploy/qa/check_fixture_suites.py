"""Fail CI if an expected integration suite is absent, empty, skipped, or unsuccessful."""
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

SUITES = (
    "com.delta.admin.tenant.RedisScheduledLeaseTest",
    "com.delta.pay.service.impl.WxPaymentSecurityTest",
    "com.delta.admin.architecture.AdminBalanceTransactionBoundaryTest",
    "com.delta.admin.architecture.AccountCommandTransactionTest",
    "com.delta.admin.ProductAddonAndBatchOrderTest",
    "com.delta.admin.AccountClosureInviteMySqlTest",
    "com.delta.common.file.service.ThumbnailRepresentationTest",
)


def verified_count(reports: Path, name: str) -> int:
    suite = ET.parse(reports / f"TEST-{name}.xml").getroot()
    cases = suite.findall("testcase")
    if (suite.tag != "testsuite" or suite.get("name") != name or not cases
            or int(suite.get("tests", "-1")) != len(cases)
            or any(int(suite.get(key, "-1")) != 0 for key in ("errors", "failures", "skipped"))
            or any(case.find(tag) is not None for case in cases for tag in ("skipped", "error", "failure"))):
        raise ValueError(f"{name}: incomplete or unsuccessful fixture suite")
    return len(cases)


if __name__ == "__main__":
    for required in SUITES:
        print(f"{required}: {verified_count(Path(sys.argv[1]), required)} passed")
