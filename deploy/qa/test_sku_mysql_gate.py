"""The SKU gate needs both current native case receipts and the matching successful suite."""
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

from check_sku_mysql import CASES, SUITE, verify_execution


class NativeSkuEvidenceTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)
        self.file = self.dir / f"TEST-{SUITE}.xml"
        self.names = sorted(CASES)

    def report(self, names, *, skipped=0, fail=False):
        root = ET.Element("testsuite", name=SUITE, tests=str(len(names)), errors="0", failures="0", skipped=str(skipped))
        for name in names:
            case = ET.SubElement(root, "testcase", name=name, classname=SUITE)
            if fail:
                ET.SubElement(case, "failure")
        ET.ElementTree(root).write(self.file)

    def test_requires_complete_success_on_both_sides(self):
        self.report(self.names)
        self.assertEqual(verify_execution(self.dir, self.names), len(CASES))
        for rows in ([], self.names[:-1], [*self.names, self.names[0]], [*self.names[1:], "foreign"]):
            with self.subTest(rows=rows), self.assertRaises(ValueError):
                verify_execution(self.dir, rows)

    def test_does_not_reuse_other_or_optimistic_reports(self):
        with self.assertRaises(FileNotFoundError):
            verify_execution(self.dir, self.names)
        for names, skipped, fail in (([], 0, False), (self.names, 1, False), (self.names, 0, True),
                                     (self.names[:-1], 0, False), (self.names[:-1] + self.names[:1], 0, False)):
            self.report(names, skipped=skipped, fail=fail)
            with self.subTest(names=names, skipped=skipped, fail=fail), self.assertRaises(ValueError):
                verify_execution(self.dir, self.names)
