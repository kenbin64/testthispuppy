"""Create a redacted, reproducible self-test summary from a completed native run.

Inputs are the actual TTP result JSON, the frozen checkout and its fresh
Maven Surefire XML files. No external calls. A mismatch refuses publication.
"""
import argparse
import hashlib
from datetime import date as iso_date
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET

def aggregate(result_path, frozen, commit, date):
    if not re.fullmatch(r"[0-9a-f]{40}", commit):
        raise ValueError("Expected an exact source commit SHA")
    iso_date.fromisoformat(date)
    result_bytes = result_path.read_bytes()
    result = json.loads(result_bytes)
    if not result.get("done") or not result.get("behaviorTestsExecuted"):
        raise ValueError("Behavioral execution not confirmed")
    if set(result.get("configuration", {}).get("checks", [])) != {"unit", "module"} or result["configuration"].get("repeat") != 1:
        raise ValueError("Unexpected test scope or repetition count")
    if Path(result["sourceTarget"]).resolve() != frozen.resolve():
        raise ValueError("Report source and frozen checkout disagree")
    rows = [r for r in result["rows"] if r.get("kind") == "unit"]
    report_digests = set()
    for row in rows:
        receipt = row.get("executionEvidence", {})
        if receipt.get("runner") != "surefire" or not receipt.get("confirmedTestsExecuted"):
            raise ValueError("Native unit evidence missing")
        report_digests.update(receipt.get("nativeReports", {}).values())
    xml_digests = set()
    modules = {}
    for module in ("puppy", "demo-app"):
        paths = sorted((frozen / module / "target" / "ttp-selftest" /
                        "surefire-reports").glob("TEST-*.xml"))
        if not paths:
            raise ValueError(f"No fresh native XML for {module}")
        tests = failures = errors = skips = 0
        for path in paths:
            xml_digests.add(hashlib.sha256(path.read_bytes()).hexdigest())
            suite = ET.parse(path).getroot()
            if suite.tag != "testsuite":
                raise ValueError("Unrecognized native XML")
            tests += int(suite.attrib["tests"])
            failures += int(suite.attrib["failures"])
            errors += int(suite.attrib["errors"])
            skips += int(suite.attrib["skipped"])
        if tests <= 0 or failures + errors + skips > tests:
            raise ValueError(f"Invalid XML counts for {module}")
        modules[module] = {"nativeTests": tests, "passed": tests - failures - errors - skips,
                           "failed": failures + errors, "skipped": skips, "suites": len(paths)}
    total = {key: sum(module[key] for module in modules.values())
             for key in ("nativeTests", "passed", "failed", "skipped")}
    if not report_digests or xml_digests != report_digests:
        raise ValueError("Native XML digests do not match the test result receipts")
    statuses = {status: sum(row.get("status") == status for row in rows)
                for status in ("pass", "fail", "skip")}
    if len(rows) != total["nativeTests"] or statuses != {
        "pass": total["passed"], "fail": total["failed"], "skip": total["skipped"]}:
        raise ValueError("Native XML and TTP unit rows disagree; do not publish")
    if (total["failed"] or total["skipped"]) and result.get("verificationStatus") == "VERIFIED":
        raise ValueError("Inconsistent verified verdict with incomplete or failing tests")
    compile_rows = [r for r in result["rows"] if r.get("kind") == "compile"]
    return {"schema": "testthispuppy-native-self-test/v1", "runDate": date,
            "sourceCommit": commit, "scope": "unit and module checks on frozen released source",
            "modules": modules, "nativeTotals": total,
            "compilationChecksPassed": sum(r.get("status") == "pass" for r in compile_rows),
            "selectedChecks": {k: result[k] for k in ("passed", "failed", "skipped", "review")},
            "verificationStatus": result["verificationStatus"], "outcome": result["outcome"],
            "behaviorTestsExecuted": result["behaviorTestsExecuted"],
            "sourceReportSha256": hashlib.sha256(result_bytes).hexdigest()}

def public_summary(evidence):
    t = evidence["nativeTotals"]
    m = evidence["modules"]
    return (f'{t["passed"]} of {t["nativeTests"]} native tests passed '
            f'({m["puppy"]["nativeTests"]} engine, {m["demo-app"]["nativeTests"]} demo); '
            f'{t["failed"]} failed, {t["skipped"]} skipped. '
            f'Run {evidence["runDate"]}; source commit {evidence["sourceCommit"][:7]}. '
            f'{evidence["compilationChecksPassed"]} separate compilation check(s) passed. '
            f'TestThisPuppy reported {evidence["verificationStatus"]} for the selected unit/module checks.')

def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--result", required=True, type=Path)
    p.add_argument("--frozen", required=True, type=Path)
    p.add_argument("--commit", required=True)
    p.add_argument("--date", required=True)
    p.add_argument("--output", required=True, type=Path)
    args = p.parse_args()
    e = aggregate(args.result, args.frozen, args.commit, args.date)
    e["publicSummary"] = public_summary(e)
    with args.output.open("x", encoding="utf-8") as out:
        json.dump(e, out, indent=2)
        out.write("\n")
    print(e["publicSummary"])

if __name__ == "__main__":
    main()