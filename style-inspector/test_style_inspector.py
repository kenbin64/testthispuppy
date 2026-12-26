"""Actual Selenium tests against a disposable loopback fixture only."""
import contextlib
import hashlib
import http.server
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import unittest
from functools import partial
from style_inspector import validate_url, validate_selector, validate_declaration
from style_patch import scoped_stylesheet

HERE = Path(__file__).resolve().parent
CHROME = os.environ.get("TTP_STYLE_CHROME")
DRIVER = os.environ.get("TTP_STYLE_DRIVER")
ARTIFACTS = os.environ.get("TTP_STYLE_QA")


class FixtureHandler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *_):
        pass


class TestStyleInspector(unittest.TestCase):
    def test_scope_rejects_remote_and_unsafe_declarations(self):
        for url in ("https://example.invalid:443/", "http://127.0.0.1/", "http://u:p@localhost:8000/",
                    "file:///tmp/test.html", "http://127.0.0.1.example.invalid:8000/"):
            with self.assertRaises(ValueError):
                validate_url(url)
        self.assertEqual(validate_url("http://127.0.0.1:8000/"), ("http", "127.0.0.1", 8000))
        for selector in ("#test { color: red; }", "#x,#y", "#main::before", "#x\\0", "x /* y */"):
            with self.assertRaises(ValueError):
                validate_selector(selector)
        for prop, value in (("background-image", "red"), ("color", "url(https://example.invalid)"),
                            ("color", "red;display:none"), ("color", "r\\65d"), ("width", "var(--x)"),
                            ("--x", "10px")):
            with self.assertRaises(ValueError):
                validate_declaration(prop, value)
        with tempfile.TemporaryDirectory() as work:
            p = Path(work).resolve()
            (p / "test.css").write_text("x {}", encoding="utf-8")
            with self.assertRaises(ValueError):
                scoped_stylesheet(p, "../test.css")
            with self.assertRaises(ValueError):
                scoped_stylesheet(p, p / "test.css")

    @unittest.skipUnless(CHROME and DRIVER, "Set TTP_STYLE_CHROME and TTP_STYLE_DRIVER to installed files")
    def test_real_browser_preview_approval_and_persisted_check(self):
        # Separate local source fixture and artifact folders; the user project is never edited.
        root = Path(ARTIFACTS).resolve() if ARTIFACTS else Path(tempfile.mkdtemp(prefix="ttp-style-qa-")).resolve()
        if ARTIFACTS:
            root.mkdir(parents=True, exist_ok=False)
        source = root / "fixture"
        source.mkdir()
        (source / "index.html").write_text("""<!doctype html><meta charset="utf-8">
<link rel="stylesheet" href="test.css"><h1>Disposable CSS test</h1>
<div id="cart" style="margin: 4px;">Cart total $10.83</div><div class="ambiguous">one</div>
<div class="ambiguous">two</div>""", encoding="utf-8")
        css = source / "test.css"
        original = b"#cart { color: rgb(12, 34, 56); background-color: white; font-size: 18px; padding: 12px; }\n"
        css.write_bytes(original)
        server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), partial(FixtureHandler, directory=str(source)))
        server.daemon_threads = True
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.server_close)
        self.addCleanup(server.shutdown)
        url = f"http://127.0.0.1:{server.server_port}/"
        plan = [{"action":"select","selector":"#cart"},
                {"action":"set","property":"color","value":"rgb(0, 100, 0)"},
                {"action":"set","property":"background-color","value":"#ffff99"},
                {"action":"set","property":"font-size","value":"24px"},
                {"action":"export"},{"action":"restore"}]
        plan_path = root / "plan.json"
        plan_path.write_text(json.dumps(plan), encoding="utf-8")
        out = root / "preview-browser"
        script = HERE / "style_inspector.py"
        result = subprocess.run([sys.executable,str(script),"--url",url,"--driver",DRIVER,"--chrome",CHROME,
                                 "--output",str(out),"--trust","--plan",str(plan_path)],capture_output=True,text=True,timeout=100)
        (root / "preview-cli.log").write_text(result.stdout + result.stderr, encoding="utf-8")
        self.assertEqual(result.returncode,0,result.stdout[-3000:]+result.stderr)
        receipt = json.loads((out / "receipt.json").read_text())
        rows = receipt["commands"]
        self.assertEqual(len(rows),6)
        self.assertEqual(receipt["outcome"],"complete")
        self.assertEqual(rows[0]["result"]["snapshot"]["computed"]["color"],"rgb(12, 34, 56)")
        self.assertEqual(rows[1]["result"]["afterComputed"],"rgb(0, 100, 0)")
        self.assertEqual(rows[2]["result"]["afterComputed"],"rgb(255, 255, 153)")
        self.assertEqual(rows[3]["result"]["afterComputed"],"24px")
        self.assertEqual(rows[5]["result"]["snapshot"]["inlineAttribute"],"margin: 4px;")
        self.assertEqual(rows[5]["result"]["snapshot"]["computed"]["color"],"rgb(12, 34, 56)")
        self.assertTrue(receipt["finalRestore"]["restored"])
        self.assertEqual(css.read_bytes(), original)
        for artifact in out.glob("*.png"):
            self.assertTrue(artifact.read_bytes().startswith(b"\x89PNG\r\n\x1a\n"))
        self.assertGreaterEqual(len(list(out.glob("*.png"))),5)
        manifest = out / rows[4]["result"]["manifest"]
        self.assertTrue(manifest.is_file())
        patch = HERE / "style_patch.py"
        review = root / "approval-preview.json"
        p = subprocess.run([sys.executable,str(patch),"preview","--root",str(source),"--stylesheet","test.css",
                            "--manifest",str(manifest),"--receipt",str(review)],capture_output=True,text=True,timeout=30)
        self.assertEqual(p.returncode,0,p.stderr+p.stdout)
        preview = json.loads(review.read_text())
        approval = preview["approvalSHA256"]
        self.assertEqual(css.read_bytes(), original)
        self.assertIn("color: rgb(0, 100, 0);",preview["review"]["diff"])
        def apply(key,dest):
            return subprocess.run([sys.executable,str(patch),"apply-approved","--preview",str(review),
                                   "--approval",key,"--output",str(dest),"--driver",DRIVER,"--chrome",CHROME],
                                  capture_output=True,text=True,timeout=150)
        denied = apply("wrong",root/"wrong-approval")
        self.assertEqual(denied.returncode,2,denied.stdout+denied.stderr)
        self.assertEqual(css.read_bytes(),original)
        self.assertFalse((root/"wrong-approval").exists())
        css.write_bytes(original+b"/* concurrent edit */")
        stale = apply(approval,root/"stale-approval")
        self.assertEqual(stale.returncode,2,stale.stdout+stale.stderr)
        self.assertEqual(css.read_bytes(),original+b"/* concurrent edit */")
        css.write_bytes(original)
        persisted = root/"approved-apply"
        approved = apply(approval,persisted)
        (root/"apply-cli.log").write_text(approved.stdout+approved.stderr,encoding="utf-8")
        self.assertEqual(approved.returncode,0,approved.stdout+approved.stderr)
        verified = json.loads((persisted/"receipt.json").read_text())
        self.assertEqual(verified["outcome"],"applied-and-verified")
        self.assertTrue(all(x["passed"] for x in verified["checks"]))
        self.assertEqual(len(verified["checks"]),3)
        self.assertEqual((persisted/"original.css").read_bytes(),original)
        self.assertEqual(verified["after"]["snapshot"]["inlineAttribute"],"margin: 4px;")
        self.assertTrue(css.read_bytes().startswith(original))
        self.assertEqual(hashlib.sha256(css.read_bytes()).hexdigest(),preview["review"]["afterSHA256"])
        # Repeat same approval cannot append twice because the original hash changed.
        duplicate = apply(approval,root/"duplicate")
        self.assertEqual(duplicate.returncode,2,duplicate.stdout+duplicate.stderr)
        self.assertEqual(hashlib.sha256(css.read_bytes()).hexdigest(),preview["review"]["afterSHA256"])
        # A wrong stylesheet may be valid CSS but not affect the loaded page.
        # Verify this safely fails and restores the exact previous file.
        rb = source / "rollback"
        rb.mkdir()
        (rb / "index.html").write_bytes((source / "index.html").read_bytes())
        (rb / "test.css").write_bytes(original)
        unused = rb / "unused.css"
        unused.write_bytes(original)
        wrong_evidence = json.loads(manifest.read_text())
        wrong_evidence["url"] = url + "rollback/index.html"
        wrong_manifest = root / "wrong-target-manifest.json"
        wrong_manifest.write_text(json.dumps(wrong_evidence), encoding="utf-8")
        wrong_review = root / "wrong-target-preview.json"
        wrong = subprocess.run([sys.executable,str(patch),"preview","--root",str(source),
                                "--stylesheet","rollback/unused.css","--manifest",str(wrong_manifest),
                                "--receipt",str(wrong_review)],capture_output=True,text=True,timeout=30)
        self.assertEqual(wrong.returncode,0,wrong.stdout+wrong.stderr)
        wrong_approval = json.loads(wrong_review.read_text())["approvalSHA256"]
        rollback_result = root / "verified-rollback"
        failed = subprocess.run([sys.executable,str(patch),"apply-approved","--preview",str(wrong_review),
                                 "--approval",wrong_approval,"--output",str(rollback_result),
                                 "--driver",DRIVER,"--chrome",CHROME],capture_output=True,text=True,timeout=150)
        self.assertEqual(failed.returncode,1,failed.stdout+failed.stderr)
        rollback_receipt = json.loads((rollback_result/"receipt.json").read_text())
        self.assertEqual(rollback_receipt["outcome"],"verification-failed-rolled-back")
        self.assertEqual(unused.read_bytes(),original)
        self.assertEqual(rollback_receipt["finalSourceSHA256"],hashlib.sha256(original).hexdigest())
        self.assertTrue(any(not check["passed"] for check in rollback_receipt["checks"]))
        print("Actual browser and source review evidence:",str(root))


if __name__ == "__main__":
    unittest.main(verbosity=2)
