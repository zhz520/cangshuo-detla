import json
import os
import sqlite3
import tempfile
import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).parent))
import financial_reconciliation


class FinancialReconciliationTests(unittest.TestCase):
    def test_database_identifier_and_container_are_validated(self):
        with self.assertRaises(ValueError):
            financial_reconciliation.audit("mysql", "delta; DROP DATABASE delta")
        with self.assertRaises(ValueError):
            financial_reconciliation.audit("mysql container", "delta")

    def test_all_zero_counts_pass(self):
        result = financial_reconciliation.audit("mysql", "delta", lambda name, sql: "0\n")
        self.assertTrue(result["passed"])
        self.assertEqual(result["totalViolations"], 0)
        self.assertEqual(len(result["checks"]), 12)

    def test_arithmetic_excludes_pending_income_but_checks_actual_balance_refunds(self):
        query = dict(financial_reconciliation.checks("main"))["transaction_arithmetic"]
        with sqlite3.connect(":memory:") as db:
            db.execute("CREATE TABLE `transaction` (type TEXT, amount NUMERIC, balance_before NUMERIC, balance_after NUMERIC)")
            db.executemany("INSERT INTO `transaction` VALUES (?, ?, ?, ?)", [
                ("REFUND_PENDING", -7, 40, 40),  # Only pending income is recovered.
                ("REFUND", -7, 40, 33),          # A settled refund debits the actual balance.
            ])
            self.assertEqual(db.execute(query).fetchone()[0], 0)
            db.execute("INSERT INTO `transaction` VALUES ('REFUND', -7, 40, 40)")
            self.assertEqual(db.execute(query).fetchone()[0], 1)

    def test_violation_and_query_error_are_reported_without_identifiers(self):
        def runner(name, sql):
            if name == "wallet_negative":
                return "2\n"
            if name == "transaction_continuity":
                raise RuntimeError("table missing")
            return "0\n"

        result = financial_reconciliation.audit("mysql", "delta", runner)
        self.assertFalse(result["passed"])
        self.assertEqual(result["totalViolations"], 2)
        wallet = next(row for row in result["checks"] if row["name"] == "wallet_negative")
        self.assertEqual(wallet["violations"], 2)
        continuity = next(row for row in result["checks"] if row["name"] == "transaction_continuity")
        self.assertEqual(continuity["status"], "error")
        self.assertNotIn("table missing", json.dumps(result))

    def test_missing_or_extra_result_cannot_pass_reconciliation(self):
        for output in ("", "0\n1"):
            with self.subTest(output=output):
                result = financial_reconciliation.audit("mysql", "delta", lambda name, sql: output)
                self.assertFalse(result["passed"])
                self.assertEqual({row["status"] for row in result["checks"]}, {"error"})

    def test_report_is_private_and_contains_no_query_text(self):
        temporary = tempfile.TemporaryDirectory(dir=os.environ.get("TEMP"))
        try:
            path = Path(temporary.name) / "finance.json"
            financial_reconciliation.write_report(
                financial_reconciliation.audit("mysql", "delta", lambda name, sql: "0\n"), path)
            text = path.read_text(encoding="utf-8")
            self.assertIn('"passed": true', text)
            self.assertNotIn("SELECT", text)
            if os.name != "nt":
                self.assertEqual(path.stat().st_mode & 0o777, 0o600)
        finally:
            temporary.cleanup()


if __name__ == "__main__":
    unittest.main()
