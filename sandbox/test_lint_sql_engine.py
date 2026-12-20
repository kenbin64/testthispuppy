from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import os

import lint_sql_engine as sql


class SqlLintEngineTest(unittest.TestCase):
    def test_missing_dependency_never_installs_without_permission(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(sql, "_cache", return_value=Path(folder)):
            with patch.object(sql, "_install") as install:
                self.assertEqual(sql.run("SELECT 1;", "18")["status"], "missing")
                self.assertEqual(sql.run("SELECT 1;", "no-such")["status"], "missing")
                self.assertEqual(sql.run("SELECT 1;\0", "18", install=True)["status"], "error")
                install.assert_not_called()

    @unittest.skipUnless(os.environ.get("TTP_TEST_PGLAST_INSTALL") == "1", "explicit wheel install only")
    def test_real_wheels_prepared_sql_and_locations(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(sql, "_cache", return_value=Path(folder)):
            for major in ("17", "18"):
                query = "PREPARE by_id(integer) AS SELECT display_name FROM demo_users WHERE id = $1;"
                passed = sql.run(query, major, install=True)
                self.assertEqual(passed["status"], "pass", passed)
                self.assertIn("PostgreSQL " + major + ".", passed["actual_version"])
                self.assertIn("1 statement", passed["detail"])
                self.assertEqual(sql.run("SELECT $1::integer, $2::text;", major)["status"], "pass")
                # Plain grammar error, not a probe against a host.
                rejected = sql.run("SELECT 'café';\nSELEC 2;", major)
                self.assertEqual(rejected["status"], "issues", rejected)
                self.assertEqual(rejected["diagnostics"][0]["line"], 2, rejected)
                self.assertEqual(rejected["diagnostics"][0]["column"], 1, rejected)
            self.assertEqual(sql.run("SELECT 1;", "19")["status"], "missing")


if __name__ == "__main__":
    unittest.main()
