"""Parse-only C# snippet checks with the installed SDK's Roslyn.

Only the bundled, trusted helper is compiled; the snippet is passed over stdin and is
never built, emitted, analyzed by project plug-ins, restored, or executed.
"""
from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

_TOOL = "Roslyn (.NET SDK)"
_LIMIT = 128 * 1024
_SDK_PATTERN = re.compile(r"^(\d+\.\d+\.\d+)\s+\[(.*)]$")
_RUNTIME_PATTERN = re.compile(r"^Microsoft\.NETCore\.App (\d+\.\d+\.\d+)\s+\[(.*)]$")
_HELPER = Path(__file__).with_name("lint_dotnet_roslyn.cs")


def _result(status, detail, actual_version=None, **fields):
    return {"status": status, "detail": detail, "tool": _TOOL,
            "actual_version": actual_version, **fields}


def _environment():
    env = dict(os.environ)
    for key in list(env):
        if key.upper() in {"DOTNET_STARTUP_HOOKS", "DOTNET_ADDITIONAL_DEPS", "DOTNET_SHARED_STORE",
                           "DOTNET_ROLL_FORWARD", "DOTNET_ROLL_FORWARD_TO_PRERELEASE"}:
            env.pop(key)
    env["DOTNET_CLI_TELEMETRY_OPTOUT"] = "1"
    env["DOTNET_NOLOGO"] = "1"
    return env


def _driver():
    executable = "dotnet.exe" if os.name == "nt" else "dotnet"
    override = os.environ.get("TTP_DOTNET_BIN")
    if override:
        path = Path(override).expanduser()
        if path.is_dir():
            path = path / executable
        if path.is_file():
            return str(path.resolve())
        return shutil.which(override)
    root = os.environ.get("DOTNET_ROOT")
    if root:
        path = Path(root).expanduser() / executable
        if path.is_file():
            return str(path.resolve())
    return shutil.which(executable)


def _requested_version(version):
    text = str(version or "default").strip().lower()
    if text in {"default", "latest", "auto", "current", "installed"}:
        return None
    match = re.fullmatch(r"(?:(?:\.net|dotnet|net)[\s-]*)?(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:\.x)?", text)
    if not match:
        raise ValueError("Select an installed .NET major (for example 8, 9 or 10).")
    return tuple(int(part) for part in match.groups() if part is not None)


def _sorted_records(output, pattern):
    records = []
    for text in output.splitlines():
        match = pattern.fullmatch(text.strip())
        if match:
            release, folder = match.groups()
            records.append((tuple(map(int, release.split("."))), release, Path(folder)))
    return sorted(records, reverse=True)


def _run_process(args, cwd, env, data=None, timeout=25):
    return subprocess.run(args, input=data, text=True, encoding="utf-8", errors="replace",
                          capture_output=True, cwd=cwd, env=env, timeout=timeout, check=False)


def _matches(requested, parts):
    return requested is None or requested == parts[:len(requested)]


def _references(sdk_root, runtime_folder, major):
    roots = [sdk_root.parent, runtime_folder.parent.parent]
    for root in dict.fromkeys(roots):
        pack = root / "packs" / "Microsoft.NETCore.App.Ref"
        if pack.is_dir():
            versions = sorted((p for p in pack.iterdir()
                               if p.name.startswith(f"{major}.") and re.fullmatch(r"\d+\.\d+\.\d+", p.name)),
                              key=lambda p: tuple(map(int, p.name.split("."))), reverse=True)
            for version in versions:
                refs = sorted((version / "ref" / f"net{major}.0").glob("*.dll"))
                if refs:
                    return refs
    return []


def _quoted(file):
    name = str(file)
    if any(char in name for char in ('"', '\r', '\n')):
        raise ValueError("The .NET installation path cannot be represented safely.")
    return f'"{name}"'


def _check_with_sdk(driver, folder, env, sdk, runtime, source):
    parts, actual, sdk_root = sdk
    _, runtime_version, runtime_folder = runtime
    roslyn = sdk_root / actual / "Roslyn" / "bincore"
    refs = _references(sdk_root, runtime_folder, parts[0])
    # The trusted helper references only the SDK's own Roslyn framework libraries.
    libraries = [roslyn / "Microsoft.CodeAnalysis.dll", roslyn / "Microsoft.CodeAnalysis.CSharp.dll"]
    if not refs or not (roslyn / "csc.dll").is_file() or not all(p.is_file() for p in libraries):
        return _result("missing", f".NET {actual} has no usable Roslyn tools or targeting pack.", actual)
    helper = folder / "RoslynSnippetHost.dll"
    config = folder / "RoslynSnippetHost.runtimeconfig.json"
    rsp = folder / "compile-helper.rsp"
    config.write_text(json.dumps({"runtimeOptions": {"tfm": f"net{parts[0]}.0", "rollForward": "Disable",
                            "framework": {"name": "Microsoft.NETCore.App", "version": runtime_version}}}), encoding="utf-8")
    lines = ["-nologo", "-nostdlib+", "-nullable:enable", "-target:exe", f"-out:{_quoted(helper)}"]
    lines.extend(f"-reference:{_quoted(p)}" for p in [*refs, *libraries])
    lines.append(_quoted(_HELPER.resolve()))
    rsp.write_text("\n".join(lines) + "\n", encoding="utf-8")
    built = _run_process([driver, str(roslyn / "csc.dll"), "-noconfig", "@" + str(rsp)], folder, env)
    if built.returncode != 0:
        return _result("error", "The selected SDK could not prepare the Roslyn checker. " +
                       (built.stderr or built.stdout).strip()[:400], actual)
    for item in libraries:
        shutil.copy2(item, folder / item.name)
    checked = _run_process([driver, "exec", "--runtimeconfig", str(config), str(helper)], folder, env, source)
    if checked.returncode != 0:
        return _result("error", "The Roslyn syntax checker could not run. " + checked.stderr.strip()[:400], actual)
    payload = json.loads(checked.stdout)
    findings = payload["diagnostics"]
    if not isinstance(findings, list):
        raise ValueError("Unexpected Roslyn checker output.")
    detail = "\n".join(f"Line {d['line']}, col {d['column']}: {d['severity']} {d['code']}: {d['message']}"
                       for d in findings) if findings else "Syntax passed. No build or execution was performed."
    formatted = payload.get("formatted")
    return _result("issues" if findings else "pass", detail, actual, diagnostics=findings,
                   **({"formatted": formatted} if isinstance(formatted, str) else {}))


def run(source, version=None):
    if not isinstance(source, str) or not source.strip() or len(source) > _LIMIT:
        return _result("error", "Paste a nonempty C# snippet of at most 128 Ki characters.")
    try:
        source.encode("utf-8", "strict")
    except UnicodeError:
        return _result("error", "The C# snippet contains invalid Unicode.")
    try:
        requested = _requested_version(version)
    except ValueError as exc:
        return _result("error", str(exc))
    driver = _driver()
    if not driver:
        return _result("missing", "No .NET SDK driver found. Install the requested SDK or set TTP_DOTNET_BIN.")
    try:
        with tempfile.TemporaryDirectory(prefix="ttp-roslyn-") as scratch:
            folder = Path(scratch)
            env = _environment()
            listed_sdks = _run_process([driver, "--list-sdks"], folder, env)
            listed_runtimes = _run_process([driver, "--list-runtimes"], folder, env)
            if listed_sdks.returncode or listed_runtimes.returncode:
                return _result("error", "The configured dotnet driver could not list SDKs and runtimes.")
            sdks = _sorted_records(listed_sdks.stdout, _SDK_PATTERN)
            sdk = next((item for item in sdks if _matches(requested, item[0])), None)
            if sdk is None:
                available = ", ".join(item[1] for item in sdks) or "none"
                return _result("missing", f"Requested .NET SDK is not installed. Available: {available}.")
            needed = sdk[0][:2]
            runtimes = _sorted_records(listed_runtimes.stdout, _RUNTIME_PATTERN)
            runtime = next((item for item in runtimes if item[0][:2] == needed), None)
            if runtime is None:
                return _result("missing", f".NET SDK {sdk[1]} needs a matching Microsoft.NETCore.App runtime.", sdk[1])
            return _check_with_sdk(driver, folder, env, sdk, runtime, source)
    except subprocess.TimeoutExpired:
        return _result("error", "The local .NET tool did not finish in time.")
    except (OSError, ValueError, TypeError, KeyError) as exc:
        return _result("error", f"Could not run the local Roslyn syntax checker: {exc}")
