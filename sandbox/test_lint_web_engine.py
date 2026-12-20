"""Tests use real local compilers when available, never auto-install toolchains."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from lint_web_engine import _find, _node, run


class LintWebTest(unittest.TestCase):
    def test_initial_missing_engine_never_installs_without_request(self):
        with patch("lint_web_engine._node", return_value="node"), patch("lint_web_engine._find", return_value=None), \
                patch("lint_web_engine._install") as install:
            result = run("javascript", "const value = 1;", "es2020")
            self.assertEqual("missing", result["status"])
            install.assert_not_called()

    def test_js_enforces_version_and_does_not_execute_the_snippet(self):
        node = _node()
        if not node or not _find(node, "eslint"):
            self.skipTest("optional local ESLint unavailable")
        source = "class Example { static { this.value = 4; } }\n"
        bad = run("javascript", source, "es2020")
        good = run("javascript", source, "2022")
        self.assertEqual("issues", bad["status"])
        self.assertIn("Parsing error", bad["detail"])
        self.assertNotIn("formatted", bad)
        self.assertIn("ECMAScript 2020", bad["actual_version"])
        self.assertIn(good["status"], ("pass", "issues"))
        self.assertNotIn("Parsing error", good["detail"])
        with tempfile.TemporaryDirectory() as temp:
            mark = Path(temp) / "must-not-be-created"
            snippet = f'import fs from "node:fs"; fs.writeFileSync({str(mark)!r}, "bad");'
            result = run("javascript", snippet, "es2024")
            self.assertIn(result["status"], ("pass", "issues"))
            self.assertFalse(mark.exists())

    def test_ts_detects_parser_problem_and_checks_exact_release(self):
        node = _node()
        tool = _find(node, "typescript") if node else None
        if not tool:
            self.skipTest("optional local TypeScript unavailable")
        result = run("typescript", "const n: number = ;", "typescript@" + tool["version"])
        self.assertEqual("issues", result["status"])
        self.assertIn("Expression expected", result["detail"])
        self.assertIn(tool["version"], result["actual_version"])
        result = run("typescript", "const n: number = 1;", "typescript@9999.9999.9999")
        self.assertEqual("missing", result["status"])

    def test_css_diagnostics_from_real_stylelint(self):
        node = _node()
        if not node or not _find(node, "stylelint"):
            self.skipTest("optional local Stylelint unavailable")
        result = run("css", "p { color: #zzzz; }", "css")
        self.assertEqual("issues", result["status"])
        self.assertIn("color-no-invalid-hex", result["detail"])

    def test_html_preview_from_real_prettier(self):
        node = _node()
        if not node or not _find(node, "prettier"):
            self.skipTest("optional local Prettier unavailable")
        result = run("html", "<div  class='ok' >hello</div>", "html5")
        self.assertEqual("issues", result["status"])
        self.assertIn('class="ok"', result["formatted"])
        self.assertIn("not semantic HTML", result["detail"])


if __name__ == "__main__":
    unittest.main()
