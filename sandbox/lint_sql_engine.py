"""PostgreSQL grammar checks via a pinned local wheel. SQL is never executed."""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import subprocess
import sys
import sysconfig
import tempfile
import threading

PINNED = {17: "7.25", 18: "8.9"}
LIMIT = 128 * 1024
_INSTALL_LOCK = threading.Lock()

_DRIVER = r"""
import importlib.metadata as metadata
import json
import sys

cache, pin, requested = sys.argv[1:]
sys.path.insert(0, cache)
try:
    dist = next(d for d in metadata.distributions(path=[cache]) if d.metadata['Name'].lower() == 'pglast')
    if dist.version != pin:
        raise ValueError('Installed pglast release does not match the pin.')
    from pglast.parser import ParseError, get_postgresql_version, parse_sql
    grammar = get_postgresql_version()
    if grammar[0] != int(requested):
        raise ValueError('Installed parser grammar does not match the requested PostgreSQL major.')
except (ImportError, StopIteration, ValueError, OSError) as exc:
    print(json.dumps({'status': 'missing', 'detail': str(exc) or 'Pinned wheel not installed.'}))
else:
    source = json.load(sys.stdin)
    version = 'PostgreSQL ' + '.'.join(map(str, grammar)) + ' grammar · pglast ' + pin
    try:
        count = len(parse_sql(source))
        result = {'status': 'pass', 'detail': f'{count} statement(s) parsed. No SQL was executed; schema, parameter types and behavior were not checked.'}
    except ParseError as exc:
        message = str(exc.args[0])[:500] if exc.args else 'PostgreSQL syntax error.'
        offset = exc.args[1] if len(exc.args) >= 2 else None
        diagnostic = {'rule': 'postgresql-syntax', 'message': message}
        if isinstance(offset, int) and 0 <= offset <= len(source):
            diagnostic['line'] = source.count('\n', 0, offset) + 1
            diagnostic['column'] = offset - source.rfind('\n', 0, offset)
        location = ('Line {line}, col {column}: '.format(**diagnostic) if 'line' in diagnostic else '')
        result = {'status': 'issues', 'detail': location + message, 'diagnostics': [diagnostic]}
    result['actual_version'] = version
    print(json.dumps(result))
"""


def _answer(status, detail, **fields):
    return {"status": status, "detail": detail, "tool": "pglast PostgreSQL parser",
            "actual_version": "unavailable", **fields}


def _major(version):
    value = str(version or "").strip().lower()
    if value in {"", "auto", "default", "latest", "detected", "postgresql", "postgres"}:
        return 18
    match = re.fullmatch(r"(?:(?:postgresql|postgres|pg)[ -]*)?(\d+)(?:\.x)?", value)
    return int(match.group(1)) if match else None


def _cache():
    platform = re.sub(r"[^a-zA-Z0-9_-]", "-", sysconfig.get_platform())
    abi = re.sub(r"[^a-zA-Z0-9_-]", "-", sysconfig.get_config_var("SOABI") or sys.implementation.cache_tag)
    return Path.home() / ".testthispuppy" / "engines" / "pglast" / f"{platform}-{abi}"


def _install(target, pin):
    env = {key: value for key, value in os.environ.items() if not key.upper().startswith("PIP_")}
    env["PIP_CONFIG_FILE"] = os.devnull
    with _INSTALL_LOCK:
        if target.is_dir():
            return
        target.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix="ttp-pglast-", dir=target.parent) as scratch:
            tmp = Path(scratch)
            prepared = tmp / "wheel"
            completed = subprocess.run(
                [sys.executable, "-I", "-m", "pip", "--isolated", "--disable-pip-version-check",
                 "--no-input", "install", "--index-url", "https://pypi.org/simple",
                 "--no-deps", "--only-binary=:all:", "--target", str(prepared), f"pglast=={pin}"],
                cwd=tmp, env=env, text=True, encoding="utf-8", errors="replace",
                capture_output=True, timeout=150, check=False)
            if completed.returncode != 0:
                message = (completed.stderr or completed.stdout).strip()
                raise ValueError("Pinned pglast wheel installation failed. " + message[-450:])
            try:
                prepared.rename(target)
            except OSError:
                if not target.is_dir():
                    raise


def run(source, version="auto", *, install=False):
    if not isinstance(source, str) or not source.strip() or len(source) > LIMIT or "\0" in source:
        return _answer("error", "Paste nonempty PostgreSQL SQL up to 128 Ki characters with no NUL bytes.")
    try:
        source.encode("utf-8", "strict")
    except UnicodeError:
        return _answer("error", "Paste PostgreSQL SQL containing valid Unicode.")
    major = _major(version)
    if major not in PINNED:
        return _answer("missing", "Available pinned PostgreSQL grammars are 17 and 18. No other grammar was substituted.")
    pin = PINNED[major]
    target = _cache() / pin
    if not target.is_dir() and not install:
        return _answer("missing", f"PostgreSQL {major} requires the local pglast {pin} wheel. Use the explicit download action.")
    try:
        if install and not target.is_dir():
            _install(target, pin)
        # No site/user imports, project files, or database client in the parser process.
        # The snippet goes only to local stdin, never into pip or a process argument.
        completed = subprocess.run(
            [sys.executable, "-I", "-S", "-X", "utf8", "-c", _DRIVER, str(target), pin, str(major)],
            input=json.dumps(source), cwd=target, text=True, encoding="utf-8",
            errors="replace", capture_output=True, timeout=12, check=False)
        if completed.returncode != 0:
            return _answer("error", "The isolated PostgreSQL parser did not finish successfully.")
        return _answer(**json.loads(completed.stdout))
    except subprocess.TimeoutExpired:
        return _answer("error", "The PostgreSQL parser or wheel installer timed out.")
    except (OSError, ValueError, TypeError) as exc:
        return _answer("error", f"Could not run the local PostgreSQL parser: {exc}")
