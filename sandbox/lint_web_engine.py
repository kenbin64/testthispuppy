"""Local, configuration-free web snippet checks using established Node parsers."""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

PINNED = {"eslint": "10.14.0", "prettier": "3.6.2", "stylelint": "17.16.0", "typescript": "5.9.3"}
RELEASE = re.compile(r"^[0-9]{1,4}\.[0-9]{1,4}\.[0-9]{1,4}$")
AUTO = {"", "auto", "detected", "default", "latest"}
LANGS = {"javascript", "typescript", "jsx", "tsx", "html", "css", "scss", "less"}
MAX_SOURCE = 512 * 1024

DRIVER = r"""
(async () => {
  const fs = require('node:fs');
  const url = require('node:url');
  const data = JSON.parse(fs.readFileSync(0, 'utf8'));
  const messages = [];
  let formatted;
  const read = async (tool) => {
    const mod = await import(url.pathToFileURL(data.engines[tool].entry).href);
    return mod.default || mod;
  };
  const note = (line, col, rule, text) => messages.push({
    line: Number(line) || 1, column: Number(col) || 1,
    rule: String(rule || 'syntax'), message: String(text || '').split(/\r?\n/)[0].slice(0, 260)
  });
  if (data.engines.eslint) {
    const lint = new (await read('eslint')).Linter({configType: 'flat'});
    const config = [{languageOptions: {ecmaVersion: data.ecma, sourceType: 'module', parserOptions: {ecmaFeatures: {jsx: data.language === 'jsx'}}},
      rules: {'no-unreachable': 'error', 'no-dupe-args': 'error', 'no-dupe-keys': 'error',
              'no-func-assign': 'error', 'no-unsafe-finally': 'error'}}];
    for (const m of lint.verify(data.source, config, {filename: 'snippet.js', allowInlineConfig: false})) {
      note(m.line, m.column, m.ruleId, m.message);
    }
  }
  if (data.engines.typescript) {
    const ts = await read('typescript');
    const tsx = data.language === 'tsx';
    const source = ts.createSourceFile(tsx ? 'snippet.tsx' : 'snippet.ts', data.source, ts.ScriptTarget.Latest, true, tsx ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
    for (const diag of source.parseDiagnostics) {
      const pos = source.getLineAndCharacterOfPosition(diag.start || 0);
      note(pos.line + 1, pos.character + 1, 'TS' + diag.code, ts.flattenDiagnosticMessageText(diag.messageText, ' '));
    }
  }
  if (data.engines.stylelint) {
    const sl = await read('stylelint');
    const outcome = await sl.lint({code: data.source, codeFilename: 'snippet.css',
      ignoreDisables: true, config: {rules: {'block-no-empty': true,
        'color-no-invalid-hex': true, 'no-duplicate-selectors': true, 'property-no-unknown': true}}});
    for (const result of outcome.results) {
      for (const m of result.warnings) note(m.line, m.column, m.rule, m.text);
      for (const e of (result.parseErrors || [])) note(e.line, e.column, 'syntax', e.text);
    }
  }
  if (data.engines.prettier) {
    const prettier = await read('prettier');
    const parsers = {javascript:'babel', jsx:'babel', typescript:'typescript', tsx:'typescript', html:'html', css:'css', scss:'scss', less:'less'};
    try {
      formatted = await prettier.format(data.source, {parser: parsers[data.language],
        filepath:{jsx:'snippet.jsx',tsx:'snippet.tsx'}[data.language], embeddedLanguageFormatting:'off', htmlWhitespaceSensitivity:'strict', endOfLine:'auto'});
    } catch (e) {
      if (!(e instanceof SyntaxError) && !e.loc) throw e;
      const at = e.loc?.start || e.loc || {};
      note(at.line, at.column, 'formatter-parser', e.message || 'Prettier could not parse this snippet.');
    }
  }
  process.stdout.write(JSON.stringify({messages, formatted}));
})().catch(e => {
  process.stdout.write(JSON.stringify({error: String(e?.message || e).split(/\r?\n/)[0].slice(0, 300)}));
});
"""


def _answer(status, detail, tool="Node tooling", actual_version="unavailable", **extras):
    return dict(status=status, detail=detail, tool=tool, actual_version=actual_version, **extras)


def _env():
    # Never pass active Node preload modules to the tool process.
    env = {name: value for name, value in os.environ.items()
           if name.upper() not in {"NODE_OPTIONS", "NODE_PATH", "NODE_V8_COVERAGE"}}
    if os.name == "nt":
        env.setdefault("NODE_USE_SYSTEM_CA", "1")
    return env


def _node():
    bin_name = "node.exe" if os.name == "nt" else "node"
    for var in ("TTP_NODE_BIN", "NODE_HOME"):
        value = os.environ.get(var)
        if not value:
            continue
        path = Path(value).expanduser()
        choices = (path / bin_name, path / "bin" / bin_name) if path.is_dir() else (path,)
        for exe in choices:
            if exe.is_file():
                return str(exe.resolve())
        found = shutil.which(value)
        if found:
            return found
    return shutil.which("node")


def _cache():
    return Path(os.environ.get("TTP_LINT_CACHE", Path.home() / ".testthispuppy" / "lint-engines")).expanduser()


def _npm_cli(node):
    directory = Path(node).resolve().parent
    candidates = [directory / "node_modules/npm/bin/npm-cli.js",
                  directory.parent / "lib/node_modules/npm/bin/npm-cli.js",
                  Path("/usr/share/nodejs/npm/bin/npm-cli.js")]
    npm = shutil.which("npm")
    if npm:
        p = Path(npm)
        candidates.extend([p.resolve(), p.parent / "node_modules/npm/bin/npm-cli.js"])
    return next((p.resolve() for p in candidates if p.suffix == ".js" and p.is_file()), None)


def _roots(node, name):
    cache = _cache()
    local = Path.home() / ".testthispuppy"
    node_dir = Path(node).resolve().parent
    yield cache / "node_modules"
    yield from (d / "node_modules" for d in sorted(cache.glob(name + "-*"), reverse=True))
    yield from (d / "node_modules" for d in sorted(local.glob(name + "-*"), reverse=True))
    yield node_dir / "node_modules"
    yield node_dir.parent / "lib/node_modules"
    if os.name == "nt" and os.environ.get("APPDATA"):
        yield Path(os.environ["APPDATA"]) / "npm/node_modules"
    yield Path("/usr/local/lib/node_modules")
    yield Path("/usr/lib/node_modules")
    yield Path("/usr/share/nodejs")


def _find(node, name, version=None):
    for parent in _roots(node, name):
        package = (parent / name).resolve()
        try:
            meta = json.loads((package / "package.json").read_text(encoding="utf-8"))
            actual = meta.get("version", "")
            if meta.get("name") != name or not RELEASE.fullmatch(actual) or (version and version != actual):
                continue
            if name == "eslint" and int(actual.split(".")[0]) < 9:
                continue  # This adapter uses ESLint's flat-config Linter API.
            exports = meta.get("exports")
            root_export = exports.get(".") if isinstance(exports, dict) else exports
            if isinstance(root_export, dict):
                root_export = root_export.get("import") or root_export.get("default") or root_export.get("require")
            entry = (package / (meta.get("main") or root_export or "index.js")).resolve()
            if entry.is_relative_to(package) and entry.is_file():
                return {"entry": str(entry), "version": actual}
        except (OSError, ValueError, TypeError, AttributeError):
            continue
    return None


def _install(node, name, version):
    # No snippet is present in this command, process environment, or installation folder.
    if name not in PINNED or not RELEASE.fullmatch(version):
        return None, "Only pinned package releases may be installed."
    if name == "eslint" and int(version.split(".")[0]) < 9:
        return None, "This adapter needs ESLint 9 or newer."
    npm = _npm_cli(node)
    if not npm:
        return None, "Cannot find npm's local CLI; install Node.js with npm first."
    cache = _cache()
    dst = cache / (name + "-" + version)
    try:
        cache.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(prefix=".install-", dir=cache) as temporary:
            workspace = Path(temporary)
            user_config = workspace / "empty-user.npmrc"
            global_config = workspace / "empty-global.npmrc"
            user_config.touch()
            global_config.touch()
            cmd = [node, str(npm), "install", "--prefix", temporary, "--ignore-scripts", "--no-fund",
                   "--userconfig", str(user_config), "--globalconfig", str(global_config),
                   "--no-audit", "--no-package-lock", "--registry=https://registry.npmjs.org",
                   "--fetch-retries=0", f"{name}@{version}"]
            proc = subprocess.run(cmd, cwd=workspace, env=_env(), capture_output=True, text=True,
                                  encoding="utf-8", errors="replace", timeout=100)
            if proc.returncode:
                return None, "npm could not install " + name + "@" + version + "; check registry access."
            try:
                os.rename(workspace / "node_modules", dst / "node_modules")
            except FileNotFoundError:
                dst.mkdir(exist_ok=True)
                if not (dst / "node_modules").exists():
                    os.rename(workspace / "node_modules", dst / "node_modules")
            except FileExistsError:
                pass
        entry = _find(node, name, version)
        return (entry, "") if entry else (None, "The installed package did not match the requested release.")
    except (OSError, subprocess.TimeoutExpired):
        return None, "Could not install the pinned package into the local tool cache."


def _choose(language, version):
    version = (version or "auto").strip().lower()
    if version.startswith("prettier@") and RELEASE.fullmatch(version.split("@", 1)[1]):
        return "prettier", version.split("@", 1)[1], "latest"
    if language in {"javascript","jsx"}:
        wanted = re.fullmatch(r"(?:es|ecmascript[\s-]*)?(2020|2022|2024)", version)
        if wanted:
            return "eslint", None, int(wanted.group(1))
        if version in AUTO:
            return "eslint", None, "latest"
    if language in {"typescript","tsx"}:
        exact = version.removeprefix("typescript@")
        if RELEASE.fullmatch(exact):
            return "typescript", exact, "latest"
        if version in AUTO:
            return "typescript", None, "latest"
    if language in {"scss","less"} and (version in AUTO or version == language):
        return "prettier", None, "latest"
    if language == "html" and (version in AUTO or version in {"html", "html5"}):
        return "prettier", None, "latest"
    if language == "css" and (version in AUTO or version == "css"):
        return "stylelint", None, "latest"
    raise ValueError("Unsupported version selection for this language. Use a version offered by the workbench.")


def run(language, source, version="auto", *, install=False):
    """Evaluate pasted source only. Project config, plugins and snippet execution are not used."""
    language = {"js": "javascript", "ts": "typescript", "html5": "html"}.get(language.lower(), language.lower())
    if language not in LANGS:
        return _answer("error", "Unsupported web snippet language.")
    if not isinstance(source, str) or not source.strip() or len(source.encode("utf-8", "surrogatepass")) > MAX_SOURCE:
        return _answer("error", "Enter a nonblank snippet no larger than 512 KiB.")
    try:
        primary, pin, ecma = _choose(language, version)
    except ValueError as exc:
        return _answer("error", str(exc))
    node = _node()
    if not node:
        return _answer("missing", "Node.js was not found. Set TTP_NODE_BIN or NODE_HOME, or add Node.js to PATH.")
    selected = _find(node, primary, pin)
    if not selected and install:
        selected, error = _install(node, primary, pin or PINNED[primary])
        if not selected:
            return _answer("missing", error, primary)
    if not selected:
        return _answer("missing", f"Local {primary}" + (f" {pin}" if pin else "") +
                       " is unavailable. Explicit tool installation can add it without sending your snippet.", primary)
    engines = {primary: selected}
    if primary != "prettier":
        formatter = _find(node, "prettier")
        if not formatter and install:
            formatter, _ = _install(node, "prettier", PINNED["prettier"])
        if formatter:
            engines["prettier"] = formatter
    payload = json.dumps({"source": source, "language": language, "engines": engines, "ecma": ecma})
    actual = ", ".join(f"{name} {meta['version']}" for name, meta in engines.items())
    if language in {"javascript","jsx"} and primary == "eslint":
        actual += f"; ECMAScript {ecma}"
    tool = " + ".join(engines)
    try:
        with tempfile.TemporaryDirectory(prefix="ttp-lint-") as neutral:
            p = subprocess.run([node, "-e", DRIVER], input=payload, cwd=neutral, env=_env(),
                               capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=25)
        if p.returncode:
            return _answer("error", "The local tool process exited unsuccessfully. Check Node/tool compatibility.", tool, actual)
        outcome = json.loads(p.stdout)
        if outcome.get("error"):
            return _answer("error", outcome["error"], tool, actual)
    except (OSError, ValueError, subprocess.TimeoutExpired):
        return _answer("error", "Could not run the isolated local parser within its time limit.", tool, actual)
    messages = sorted(outcome["messages"], key=lambda m: (m["line"], m["column"], m["rule"]))
    formatted = outcome.get("formatted")
    if any(m["rule"] in {"syntax", "formatter-parser"} or re.fullmatch(r"TS[0-9]+", m["rule"]) for m in messages):
        # Never present permissive formatter output as a fix for a rejected grammar.
        formatted = None
    notes = {
        "typescript": "TypeScript parser only; not project type-checking.",
        "javascript": "Module syntax and selected ESLint rules." if primary == "eslint" else "Prettier parser only.",
        "jsx": "JSX syntax and selected ESLint rules; not React rendering, hooks, or accessibility.",
        "tsx": "TSX syntax; not React rendering or project type checking.",
        "scss": "SCSS parsing and formatting only; no import resolution or Sass compilation.",
        "less": "Less parsing and formatting only; no import resolution or Less compilation.",
        "html": "HTML parser and formatting; not semantic HTML or accessibility validation.",
        "css": "CSS parser and selected Stylelint rules." if primary == "stylelint" else "Prettier parser only.",
    }[language]
    if formatted is None and "prettier" not in engines:
        notes += " Format preview requires local Prettier."
    if messages:
        rendered = "\n".join(f"{m['line']}:{m['column']} {m['rule']}: {m['message']}" for m in messages[:30])
        extra = f"\n{len(messages) - 30} more finding(s)." if len(messages) > 30 else ""
        return _answer("issues", notes + "\n" + rendered + extra, tool, actual,
                       **({"formatted": formatted} if formatted is not None else {}))
    if formatted is not None and source != formatted:
        return _answer("issues", notes + " Formatting differs from Prettier's defaults; preview only.", tool, actual,
                       formatted=formatted)
    return _answer("pass", notes + " No enabled findings.", tool, actual,
                   **({"formatted": formatted} if formatted is not None else {}))
