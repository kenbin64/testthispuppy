"""Review and apply a single append-only CSS override, then verify in local Chrome."""
import argparse
import difflib
import hashlib
import json
import os
from pathlib import Path
import stat
import tempfile

from style_inspector import Inspector, LocalChrome, validate_declaration, validate_selector, validate_url

MAX_SOURCE = 2_000_000


def digest(data):
    return hashlib.sha256(data).hexdigest()


def json_write(path, data):
    with Path(path).open("x", encoding="utf-8") as f:
        json.dump(data, f, sort_keys=True, indent=2)


def canonical(data):
    return json.dumps(data, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")


def scoped_stylesheet(root, relative):
    root = Path(root)
    if not root.is_absolute() or not root.is_dir() or root.resolve() != root:
        raise ValueError("Use the absolute, resolved local source root.")
    rel = Path(relative)
    if rel.is_absolute() or rel.drive or rel.root or not rel.parts or any(p in {"..", ".", ".git"} for p in rel.parts):
        raise ValueError("Source stylesheet must be a relative path within the chosen root.")
    candidate = root / rel
    if not candidate.is_file() or candidate.suffix.lower() != ".css":
        raise ValueError("Select an existing .css stylesheet.")
    resolved = candidate.resolve(strict=True)
    if resolved != candidate or not resolved.is_relative_to(root) or candidate.stat().st_nlink != 1:
        raise ValueError("Refuse symlink, junction, hardlink or source outside scope.")
    for p in [root, *candidate.parents]:
        if p.is_symlink():
            raise ValueError("Refuse link-based scope.")
        if p == root:
            break
    return resolved


def source_bytes(path):
    if path.stat().st_size > MAX_SOURCE:
        raise ValueError("Stylesheet larger than 2 MB.")
    data = path.read_bytes()
    data.decode("utf-8-sig")
    if b"\0" in data:
        raise ValueError("Stylesheet must be UTF-8 text.")
    return data


def make_override(evidence, before):
    validate_url(evidence["url"])
    selector = validate_selector(evidence["selector"])
    changes = evidence["changes"]
    expected = evidence["expectedComputed"]
    if (not isinstance(changes, dict) or not 1 <= len(changes) <= 30
            or not isinstance(expected, dict) or set(expected) != set(changes)
            or any(not isinstance(v, str) or len(v) > 1000 for v in expected.values())):
        raise ValueError("Malformed or oversized review evidence.")
    order = evidence.get("declarationOrder")
    if not isinstance(order, list) or len(order) != len(changes) or set(order) != set(changes):
        raise ValueError("Missing or invalid declaration order.")
    declarations = []
    for key in order:
        d = changes[key]
        prop, value, important = validate_declaration(key, d["value"], d["important"])
        declarations.append(f"  {prop}: {value}{' !important' if important else ''};")
    # Preserve the original bytes. Append only a reviewable rule, not a
    # speculative replacement of an existing rule or an inferred source file.
    newline = "\r\n" if b"\r\n" in before else "\n"
    addition = newline.join(["", "/* TestThisPuppy CSS override */", selector + " {",
                             *declarations, "}", ""])
    return addition.encode("utf-8")


def preview(root, relative, evidence, receipt):
    path = scoped_stylesheet(root, relative)
    before = source_bytes(path)
    addition = make_override(evidence, before)
    after = before + addition
    diff = "".join(difflib.unified_diff(before.decode("utf-8-sig").splitlines(keepends=True),
                                         after.decode("utf-8-sig").splitlines(keepends=True),
                                         fromfile=str(relative) + " (original)",
                                         tofile=str(relative) + " (proposed)"))
    reviewed = {"version": 1, "root": str(Path(root)), "stylesheet": str(relative),
                "beforeSHA256": digest(before), "afterSHA256": digest(after),
                "evidence": evidence, "appendText": addition.decode("utf-8"), "diff": diff,
                "operation": "append-only-override"}
    approved = digest(canonical(reviewed))
    json_write(receipt, {"review": reviewed, "approvalSHA256": approved, "status": "preview-not-applied"})
    return approved


def atomic_write(path, data, expected_hash):
    if digest(source_bytes(path)) != expected_hash:
        raise ValueError("Source changed since review; create a fresh preview.")
    mode = stat.S_IMODE(path.stat().st_mode)
    fd, temp = tempfile.mkstemp(prefix=".ttp-css-", suffix=".tmp", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        os.chmod(temp, mode)
        if digest(source_bytes(path)) != expected_hash:
            raise ValueError("Source changed during apply.")
        os.replace(temp, path)
    finally:
        if os.path.exists(temp):
            os.unlink(temp)


def apply_approved(preview_path, approval, output, driver_path, chrome_path):
    package = json.loads(Path(preview_path).read_text(encoding="utf-8-sig"))
    review = package["review"]
    if package.get("status") != "preview-not-applied" or digest(canonical(review)) != approval or package.get("approvalSHA256") != approval:
        raise ValueError("Approval must match the exact reviewed preview SHA-256.")
    if review.get("operation") != "append-only-override" or review.get("version") != 1:
        raise ValueError("Unsupported approved operation.")
    path = scoped_stylesheet(review["root"], review["stylesheet"])
    before = source_bytes(path)
    if digest(before) != review["beforeSHA256"]:
        raise ValueError("Source changed since review; create a fresh preview.")
    ev = review["evidence"]
    addition = make_override(ev, before)
    after = before + addition
    if digest(after) != review["afterSHA256"] or addition.decode("utf-8") != review["appendText"]:
        raise ValueError("Proposal no longer matches reviewed bytes.")
    output = Path(output)
    output.mkdir(parents=True, exist_ok=False)
    backup = output / "original.css"
    with backup.open("xb") as f:
        f.write(before)
    result = {"approvalSHA256": approval, "stylesheet": review["stylesheet"],
              "beforeSHA256": digest(before), "approvedSHA256": digest(after),
              "backup": backup.name, "outcome": "not-applied"}
    browser = None
    applied = False
    try:
        # Verify original route and selector using fresh Chrome before writing.
        browser = LocalChrome(driver_path, chrome_path)
        baseline = Inspector(browser.driver, ev["url"], output / "baseline")
        result["before"] = baseline.select(ev["selector"])
        browser.close()
        browser = None
        atomic_write(path, after, review["beforeSHA256"])
        applied = True
        # New profile and navigation so verification observes persisted CSS,
        # NOT a previous inline preview.
        browser = LocalChrome(driver_path, chrome_path)
        verify = Inspector(browser.driver, ev["url"], output / "verify")
        current = verify.select(ev["selector"])
        result["after"] = current
        result["checks"] = [{"property": p, "expected": want, "observed": current["snapshot"]["computed"].get(p),
                             "passed": current["snapshot"]["computed"].get(p) == want}
                            for p, want in ev["expectedComputed"].items()]
        if result["checks"] and all(row["passed"] for row in result["checks"]):
            result["outcome"] = "applied-and-verified"
        else:
            raise RuntimeError("Persisted computed styles did not match reviewed preview.")
    except Exception as exc:
        result["error"] = str(exc).split("\n", 1)[0]
        if applied:
            try:
                # Revert only our exact bytes; never overwrite concurrent edits.
                atomic_write(path, before, review["afterSHA256"])
                result["outcome"] = "verification-failed-rolled-back"
            except Exception as rollback_error:
                result["outcome"] = "verification-failed-manual-review"
                result["rollbackError"] = str(rollback_error).split("\n", 1)[0]
    finally:
        if browser:
            browser.close()
        result["finalSourceSHA256"] = digest(source_bytes(path))
        json_write(output / "receipt.json", result)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("preview")
    p.add_argument("--root", required=True)
    p.add_argument("--stylesheet", required=True)
    p.add_argument("--manifest", required=True)
    p.add_argument("--receipt", required=True)
    a = sub.add_parser("apply-approved")
    a.add_argument("--preview", required=True)
    a.add_argument("--approval", required=True)
    a.add_argument("--output", required=True)
    a.add_argument("--driver", required=True)
    a.add_argument("--chrome", required=True)
    args = parser.parse_args()
    try:
        if args.command == "preview":
            print(preview(args.root, args.stylesheet, json.loads(Path(args.manifest).read_text(encoding="utf-8-sig")), args.receipt))
            return 0
        r = apply_approved(args.preview, args.approval, args.output, args.driver, args.chrome)
        print(json.dumps({"outcome": r["outcome"], "checks": r.get("checks", []), "error": r.get("error")}))
        return 0 if r["outcome"] == "applied-and-verified" else 1
    except Exception as exc:
        print(json.dumps({"outcome": "rejected", "error": str(exc)}))
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
