from pathlib import Path
import unittest
from unittest.mock import patch

import lint_dotnet_engine as dotnet


class DotnetLintTests(unittest.TestCase):
    def test_invalid_or_missing_arch_does_not_fall_back(self):
        self.assertEqual(dotnet.run("class X {}", "bad")["status"], "error")
        with patch.dict("os.environ", {"TTP_DOTNET_BIN": str(Path.cwd() / "missing-driver-ttp")}):
            self.assertEqual(dotnet.run("class X {}", "10")["status"], "missing")
        if dotnet._driver():
            self.assertEqual(dotnet.run("class X {}", "999.0")["status"], "missing")

    def test_real_roslyn_formats_and_reports_locations_without_executing(self):
        if not dotnet._driver():
            self.skipTest(".NET SDK driver not installed")
        passed = dotnet.run('System.Environment.Exit(42); class Probe{void Ping(){int a=1;}}')
        if passed["status"] == "missing":
            self.skipTest(passed["detail"])
        self.assertEqual(passed["status"], "pass", passed)
        self.assertIn("    void Ping()", passed["formatted"])
        self.assertIn("int a = 1;", passed["formatted"])
        self.assertRegex(passed["actual_version"], r"^\d+\.\d+\.\d+$")
        major = passed["actual_version"].split(".")[0]
        bad = dotnet.run("class X {\n    int a = ;\n}", major)
        self.assertEqual(bad["status"], "issues", bad)
        self.assertEqual(bad["diagnostics"][0]["line"], 2)
        self.assertNotIn("formatted", bad)


if __name__ == "__main__":
    unittest.main()
