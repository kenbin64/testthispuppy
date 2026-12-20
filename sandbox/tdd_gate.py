"""Record red/green/refactor evidence without using AI or executing target code."""
import argparse
import hashlib
import json
from pathlib import Path
import sys

KINDS = {"unit", "http", "browser", "macro", "desktop"}
BLOCKERS = {"setup", "cleanup", "isolation", "database", "module", "build", "syntax", "types"}
LIMIT = 16 * 1024 * 1024

def read_doc(path):
    with Path(path).open("rb") as src:
        raw = src.read(LIMIT + 1)
    if len(raw) > LIMIT:
        raise ValueError("Input file exceeds the evidence size limit.")
    document = json.loads(raw)
    if not isinstance(document, dict):
        raise ValueError("Expected an evidence or report object.")
    return document, hashlib.sha256(raw).hexdigest()

def test_hashes(files):
    output = {}
    for name in files:
        path = Path(name).resolve(strict=True)
        if not path.is_file():
            raise ValueError("Select approved test definitions as files, not directories.")
        with path.open("rb") as source:
            raw = source.read(LIMIT + 1)
        if len(raw) > LIMIT:
            raise ValueError("Test definition exceeds the evidence size limit.")
        output[str(path)] = hashlib.sha256(raw).hexdigest()
    return output

def capture(report, files, phase, kind, name, expected_failure=None):
    report, report_hash = read_doc(report)
    if kind not in KINDS or phase not in ("red", "green", "refactor"):
        raise ValueError("Select a supported test kind and phase.")
    rows = report.get("results")
    if not isinstance(rows, list) or any(not isinstance(row, dict)
            or type(row.get("passed")) is not bool for row in rows):
        raise ValueError("Invalid test report rows.")
    matches = [r for r in rows if (r.get("kind"), r.get("name")) == (kind, name)]
    if len(matches) != 1:
        raise ValueError("The report must contain exactly one row matching this test kind and name.")
    found = matches[0]
    if found.get("status") in ("skip", "skipped"):
        raise ValueError("Skipped checks are not red or green evidence.")
    if any(r.get("kind") in BLOCKERS and not r["passed"] for r in rows):
        raise ValueError("A setup/build/cleanup failure is not a product-behavior assertion.")
    if phase == "red":
        if not isinstance(expected_failure, str) or not expected_failure.strip():
            raise ValueError("Describe the intended failing assertion with --red-detail.")
        if found["passed"] or expected_failure not in str(found.get("detail", "")):
            raise ValueError("The selected test must fail with the intended assertion.")
    else:
        if not found["passed"] or any(not r["passed"] for r in rows):
            raise ValueError("The selected test and the recorded regression run must both pass.")
    return {"schema": 1, "phase": phase, "kind": kind, "check": name, "tests": test_hashes(files),
            "reportSha256": report_hash, "ranAt": report.get("ranAt"), "passed": found["passed"]}

def verify(red, green, refactor=None):
    a, _ = read_doc(red)
    b, _ = read_doc(green)
    docs = [(a, "red", False), (b, "green", True)]
    if refactor:
        c, _ = read_doc(refactor)
        docs.append((c, "refactor", True))
    for document, phase, passed in docs:
        if (document.get("schema"), document.get("phase"), document.get("passed")) != (1, phase, passed):
            raise ValueError("Evidence phases or results do not match the requested sequence.")
        signature = ("kind", "check", "tests")
        if not document.get("tests") or any(document.get(k) != a.get(k) for k in signature):
            raise ValueError("The selected check or approved test definitions changed between runs.")
    if len({item[0].get("reportSha256") for item in docs}) != len(docs):
        raise ValueError("Each phase must use a distinct test report.")
    return "Red -> green" + (" -> refactor" if refactor else "") + ": recorded results agree and the supplied test definitions match."

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="operation", required=True)
    c = sub.add_parser("capture")
    c.add_argument("--phase", choices=("red","green","refactor"), required=True)
    c.add_argument("--report", required=True)
    c.add_argument("--suite", action="append", required=True, help="An approved test definition; repeat for additional files.")
    c.add_argument("--kind", choices=sorted(KINDS), required=True)
    c.add_argument("--check", required=True)
    c.add_argument("--red-detail", help="Expected assertion text identifying the intended red failure.")
    c.add_argument("--out", required=True)
    v = sub.add_parser("verify")
    v.add_argument("--red", required=True)
    v.add_argument("--green", required=True)
    v.add_argument("--refactor")
    options = parser.parse_args()
    try:
        if options.operation == "capture":
            evidence = capture(options.report, options.suite, options.phase, options.kind, options.check, options.red_detail)
            out = Path(options.out)
            out.parent.mkdir(parents=True, exist_ok=True)
            with out.open("x", encoding="utf-8") as file:
                json.dump(evidence, file, indent=2)
            print(out.resolve())
        else:
            print(verify(options.red, options.green, options.refactor))
        return 0
    except (OSError, ValueError) as exc:
        print("TDD evidence refused: " + str(exc), file=sys.stderr)
        return 1

if __name__ == "__main__":
    sys.exit(main())
