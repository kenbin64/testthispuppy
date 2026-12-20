import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import capsule

class ContractTests(unittest.TestCase):
    def parse(self, value):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)/"suite.json"
            p.write_text(json.dumps(value), encoding="utf-8")
            return capsule.spec_from(p)

    def case(self, **overrides):
        return {"name": "fixture", "method": "GET", "path": "/demo", "expect": {"status": 200}, **overrides}

    def test_demo_contract_validates(self):
        self.assertEqual(3, len(capsule.spec_from(Path(__file__).with_name("demo.json"))["cases"]))

    def test_refuses_external_or_double_slash_targets_and_host_header(self):
        for case in (self.case(path="https://example.invalid/"),
                     self.case(path="//example.invalid/"),
                     self.case(headers={"Host": "example.invalid"})):
            with self.subTest(case=case), self.assertRaises(ValueError):
                self.parse({"cases": [case]})

    def test_checks_status_body_headers_and_json_without_exposing_response(self):
        case = self.case(expect={"status": 200, "json": {"success": True}, "headerContains": {"content-type": "application/json"}})
        with patch.object(capsule, "exchange", return_value=(200, {"content-type": "application/json"}, b'{"success":1}')):
            result = capsule.check_http(case)
        self.assertFalse(result["passed"])
        self.assertEqual("HTTP 200: JSON did not match", result["detail"])

    def test_redirect_is_a_response_and_never_a_followup_request(self):
        with patch.object(capsule, "exchange", return_value=(302, {"location": "https://example.invalid/"}, b"")) as request:
            case = self.case(expect={"status": 302})
            self.assertTrue(capsule.check_http(case)["passed"])
            request.assert_called_once()

if __name__ == "__main__":
    unittest.main()
