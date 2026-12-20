from pathlib import Path
import json
import tempfile
import unittest
import tdd_gate

class RedGreenTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.p = Path(self.tmp.name)
        self.suite = self.p/"approved.json"
        self.suite.write_text('{"expected": 200}')
        self.red = self.p/"red.json"
        self.green = self.p/"green.json"

    def capture(self, passed, phase, kind="http", blocker=False, expected="expected HTTP 200"):
        rows = [{"kind":kind,"name":"save","passed":passed,
                 "detail":"HTTP 200" if passed else "HTTP 500: expected HTTP 200"}]
        if blocker:
            rows.append({"kind":"setup","name":"service","passed":False,"detail":"failed startup"})
        p = self.p/(phase+"-report.json")
        p.write_text(json.dumps({"results":rows}))
        return tdd_gate.capture(p,[self.suite],phase,"http","save",expected)

    def test_freezes_approved_inputs_across_runs(self):
        self.red.write_text(json.dumps(self.capture(False,"red")))
        self.green.write_text(json.dumps(self.capture(True,"green")))
        self.assertIn("recorded results agree",tdd_gate.verify(self.red,self.green))
        self.suite.write_text('{"expected": 201}')
        self.green.write_text(json.dumps(self.capture(True,"green")))
        with self.assertRaisesRegex(ValueError,"changed"):
            tdd_gate.verify(self.red,self.green)

    def test_wrong_failure_is_not_tdd_evidence(self):
        with self.assertRaisesRegex(ValueError,"intended assertion"):
            self.capture(False,"red",expected="different error")
        with self.assertRaisesRegex(ValueError,"setup"):
            self.capture(False,"red",blocker=True)

    def test_green_must_pass(self):
        with self.assertRaisesRegex(ValueError,"must both pass"):
            self.capture(False,"green")

if __name__=="__main__":
    unittest.main()
