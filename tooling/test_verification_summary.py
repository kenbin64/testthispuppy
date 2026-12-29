import hashlib
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

def load(name, filename):
    spec = importlib.util.spec_from_file_location(name, Path(__file__).with_name(filename))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module

summary = load("summary", "verification-summary.py")
sync = load("sync", "sync-verification.py")
COMMIT = "a" * 40

class VerificationSummaryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.result = self.root / "result.json"
        self.rows = []
        for module in ("puppy", "demo-app"):
            folder = self.root / module / "target/ttp-selftest/surefire-reports"
            folder.mkdir(parents=True)
            xml = folder / f"TEST-{module}.xml"
            xml.write_text('<testsuite tests="1" failures="0" errors="0" skipped="0"/>')
            digest = hashlib.sha256(xml.read_bytes()).hexdigest()
            self.rows.append({"kind":"unit", "status":"pass", "executionEvidence":
                {"runner":"surefire", "confirmedTestsExecuted":True,
                 "nativeReports":{str(xml):digest}}})
        self.report = {"done":True,"behaviorTestsExecuted":True,"sourceTarget":str(self.root),
                       "configuration":{"checks":["unit","module"],"repeat":1},
                       "rows":self.rows+[{"kind":"compile","status":"pass"}],
                       "passed":3,"failed":0,"skipped":0,"review":0,
                       "verificationStatus":"VERIFIED","outcome":"passed_selected_checks"}
    def run_aggregate(self):
        self.result.write_text(json.dumps(self.report))
        return summary.aggregate(self.result, self.root, COMMIT, "2026-12-29")
    def test_verified_native_counts_differ_from_total_rows(self):
        result = self.run_aggregate()
        self.assertEqual(result["nativeTotals"]["nativeTests"], 2)
        self.assertEqual(result["compilationChecksPassed"], 1)
        self.assertEqual(result["selectedChecks"]["passed"], 3)
    def test_no_behavior_invalid(self):
        self.report["behaviorTestsExecuted"] = False
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_missing_xml_invalid(self):
        (self.root/"puppy/target/ttp-selftest/surefire-reports/TEST-puppy.xml").unlink()
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_changed_xml_invalid_even_when_counts_match(self):
        p = self.root/"puppy/target/ttp-selftest/surefire-reports/TEST-puppy.xml"
        p.write_text(p.read_text()+"\n")
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_missing_native_evidence_invalid(self):
        self.rows[0]["executionEvidence"]["confirmedTestsExecuted"]=False
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_row_disagreement_invalid(self):
        self.report["rows"][0]["status"]="fail"
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_repeated_run_rejected(self):
        self.report["configuration"]["repeat"]=2
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_source_mismatch_rejected(self):
        self.report["sourceTarget"]=str(self.root/"other")
        with self.assertRaises(ValueError): self.run_aggregate()
    def test_sync_markers_exact(self):
        self.assertEqual(sync.render("a"+sync.START+"old"+sync.END+"z","new"),
                         "a"+sync.START+"new"+sync.END+"z")
        with self.assertRaises(ValueError): sync.render("no marker","new")

if __name__ == "__main__": unittest.main()