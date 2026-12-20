"""Parse and optionally format text locally. Never evaluate user snippets."""
import json
from lint_runtime_install import cached_binaries
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from xml.dom import Node, minidom
from xml.parsers.expat import ExpatError

HOME = Path(__file__).resolve().parent
LIMIT = 128 * 1024

LANGUAGES = {
    "java": ("Java", [("auto", "Installed JDK"), ("17", "Java 17"), ("21", "Java 21"), ("25", "Java 25")]),
    "csharp": ("C# / .NET", [("auto", "Installed SDK defaults"), ("8", ".NET 8 / C# 12"), ("9", ".NET 9 / C# 13"), ("10", ".NET 10 / C# 14")]),
    "python": ("Python", [("auto", "Installed Python"), ("3.11", "Python 3.11"), ("3.12", "Python 3.12"), ("3.13", "Python 3.13"), ("3.14", "Python 3.14")]),
    "javascript": ("JavaScript", [("auto", "Current installed parser"), ("2020", "ECMAScript 2020"), ("2022", "ECMAScript 2022"), ("2024", "ECMAScript 2024")]),
    "typescript": ("TypeScript", [("auto", "Installed TypeScript"), ("typescript@5.9.3", "TypeScript 5.9.3")]),
    "jsx": ("React JSX", [("auto", "Current installed parser"), ("2020", "ECMAScript 2020 + JSX"), ("2022", "ECMAScript 2022 + JSX"), ("2024", "ECMAScript 2024 + JSX")]),
    "tsx": ("React TSX", [("auto", "Installed TypeScript"), ("typescript@5.9.3", "TypeScript 5.9.3 + JSX")]),
    "scss": ("SCSS (Sass)", [("scss", "SCSS parser")]),
    "less": ("Less", [("less", "Less parser")]),
    "go": ("Go", [("auto", "Installed Go"), ("1.25", "Go 1.25"), ("1.26", "Go 1.26"), ("1.27", "Go 1.27")]),
    "sql": ("SQL (PostgreSQL)", [("auto", "Default PostgreSQL parser"), ("17", "PostgreSQL 17 grammar"), ("18", "PostgreSQL 18 grammar")]),
    "json": ("JSON", [("auto", "RFC 8259")]),
    "xml": ("XML", [("auto", "XML 1.0")]),
    "html": ("HTML", [("html5", "HTML Living Standard parser")]),
    "css": ("CSS", [("css", "CSS parser (no single CSS version)")]),
}

def result(status, detail, tool, actual_version="", formatted=None):
    data = dict(status=status, detail=detail, tool=tool, actual_version=actual_version)
    if formatted is not None:
        data["formatted"] = formatted
    return data

def call(argv, *, cwd=None, timeout=25):
    return subprocess.run([str(x) for x in argv], cwd=cwd, capture_output=True, text=True,
                          encoding="utf-8", errors="replace", timeout=timeout)

def executables(var, home_var, executable, folders):
    ext = ".exe" if os.name == "nt" else ""
    exe = executable + ext
    if os.environ.get(var):
        yield [os.environ[var]]
    if os.environ.get(home_var):
        home = Path(os.environ[home_var])
        for p in home / exe, home / "bin" / exe, home / "Scripts" / exe:
            if p.is_file():
                yield [str(p)]
    found = shutil.which(executable)
    if found:
        yield [found]
    for p in folders:
        if p.is_file():
            yield [str(p)]

def choose(candidates, flag, wanted, extract):
    seen, known = set(), []
    for command in candidates:
        key = tuple(command)
        if key in seen:
            continue
        seen.add(key)
        try:
            r = call(command + [flag], timeout=5)
            output = (r.stdout + r.stderr).strip()
            version = extract(output) if r.returncode == 0 else None
        except (OSError, subprocess.SubprocessError):
            continue
        if version:
            known.append(version)
            if wanted == "auto" or version == wanted or version.startswith(wanted + "."):
                return command, output, known
    return None, "", known

def version_number(output):
    m = re.search(r"\b(\d+\.\d+(?:\.\d+)?)\b", output)
    return m[1] if m else None

def quality_notes(source, language):
    if language in ("python", "json", "xml", "html"):
        select = lambda line: line.endswith((" ", "\t"))
    else:
        select = lambda line: line.endswith((" ", "\t")) or line.startswith("\t")
    hits = [str(i) for i, line in enumerate(source.splitlines(), 1) if select(line)]
    return ("\nIndentation or trailing whitespace to review on line(s) " + ", ".join(hits[:20]) + "."
            if hits else "")

PY_CHECK = "import pathlib, sys; p=pathlib.Path(sys.argv[1]); compile(p.read_text(encoding='utf-8'), 'snippet.py', 'exec', dont_inherit=True); print('Python parser accepted the syntax.')"

def python(source, wanted):
    known_folders = list(cached_binaries("python", wanted))
    if os.name == "nt":
        local = Path(os.environ.get("LOCALAPPDATA", Path.home()))
        known_folders += sorted((local / "Programs" / "Python").glob("Python*/python.exe"), reverse=True)
    candidates = list(executables("TTP_PYTHON_BIN", "VIRTUAL_ENV", "python", known_folders))
    if os.name == "nt" and shutil.which("py"):
        candidates += [[shutil.which("py"), "-" + wanted]] if wanted != "auto" else [[shutil.which("py"), "-3"]]
    if shutil.which("python3"):
        candidates.append([shutil.which("python3")])
    candidates.append([sys.executable])
    binpath, actual, known = choose(candidates, "--version", wanted, version_number)
    if not binpath:
        return result("missing", "No matching Python interpreter. Detected: " + (", ".join(dict.fromkeys(known)) or "none"), "Python ast")
    with tempfile.TemporaryDirectory(prefix="ttp-py-lint-") as tmp:
        path = Path(tmp)/"snippet.py"
        path.write_bytes(source.encode("utf-8"))
        r = call(binpath + ["-I", "-S", "-c", PY_CHECK, str(path)], cwd=tmp)
        if r.returncode:
            detail = (r.stderr or r.stdout).splitlines()
            return result("issues", "\n".join(detail[-5:]), "Python ast", actual)
        return result("pass", r.stdout.strip() + quality_notes(source, "python") + "\nProgram behavior was not executed.", "Python ast", actual)

def java(source, wanted):
    roots = [Path(p) for p in (os.environ.get("ProgramFiles"), os.environ.get("LOCALAPPDATA")) if p]
    folders = list(cached_binaries("java", wanted))
    for root in roots:
        for pattern in ("Eclipse Adoptium/jdk-*/bin/javac.exe", "Microsoft/jdk-*/bin/javac.exe", "Java/jdk-*/bin/javac.exe",
                        "Programs/Eclipse Adoptium/jdk-*/bin/javac.exe"):
            folders.extend(sorted(root.glob(pattern), reverse=True))
    binpath, actual, known = choose(executables("TTP_JAVAC_BIN", "JAVA_HOME", "javac", folders), "-version", wanted, version_number)
    if not binpath:
        return result("missing", "No matching JDK. Detected: " + (", ".join(dict.fromkeys(known)) or "none"), "JDK syntax parser")
    javac = Path(binpath[0])
    if not javac.is_absolute():
        found = shutil.which(str(javac))
        if not found:
            return result("error", "Cannot locate the selected JDK executable.", "JDK syntax parser", actual)
        javac = Path(found)
    java_bin = javac.with_name("java.exe" if os.name == "nt" else "java")
    if not java_bin.is_file():
        return result("missing", "The matching Java runtime is not beside javac. Set JAVA_HOME to the full JDK.", "JDK syntax parser", actual)
    with tempfile.TemporaryDirectory(prefix="ttp-java-lint-") as tmp:
        path = Path(tmp)/"Snippet.txt"
        path.write_bytes(source.encode("utf-8"))
        r = call([java_bin, HOME/"LintJavaSnippet.java", path], cwd=tmp)
        if r.returncode:
            return result("issues" if r.returncode == 2 else "error", (r.stdout + r.stderr).strip()[-4500:], "JDK syntax parser", actual)
        return result("pass", r.stdout.strip() + quality_notes(source, "java") + "\nType checking and program behavior were not executed.", "JDK syntax parser", actual)

def json_value(source):
    def pairs(items):
        obj = {}
        for k, v in items:
            if k in obj:
                raise ValueError("Duplicate JSON object key: " + repr(k))
            obj[k] = v
        return obj
    def reject_constant(value):
        raise ValueError("Not an RFC 8259 number: " + value)
    try:
        json.loads(source, object_pairs_hook=pairs, parse_constant=reject_constant)
    except (ValueError, RecursionError) as exc:
        return result("issues", str(exc), "Python JSON parser", "RFC 8259")
    # Token-based whitespace formatting preserves numeric lexemes, escapes, and key order.
    tokens = re.findall(r'"(?:[^"\\]|\\.)*"|[^\s{},:\[\]]+|[{},:\[\]]', source, re.S)
    chunks = []
    depth = 0
    for i, token in enumerate(tokens):
        if depth > 150:
            return result("pass", "JSON syntax is valid. Formatting was withheld for deeply nested input.", "Python JSON parser", "RFC 8259")
        prev = tokens[i-1] if i else ""
        following = tokens[i+1] if i + 1 < len(tokens) else ""
        if token in ["{","["]:
            depth += 1
            chunks.append(token + ("\n" + "  "*depth if following not in ["}","]"] else ""))
        elif token in ["}","]"]:
            depth -= 1
            chunks.append(("\n" + "  "*depth if prev not in ["{","["] else "") + token)
        elif token == ",":
            chunks.append(",\n" + "  "*depth)
        elif token == ":":
            chunks.append(": ")
        else:
            chunks.append(token)
    return result("pass", "JSON syntax is valid; duplicate keys were checked. No JSON Schema was supplied.",
                  "Python JSON parser", "RFC 8259", "".join(chunks) + "\n")

def xml_value(source):
    if re.search(r"<!\s*(DOCTYPE|ENTITY)\b", source, re.I):
        return result("issues", "DTD and entity declarations are not accepted by this local parser.", "Python Expat", "XML 1.0")
    version = re.match(r"\ufeff?<\?xml\s+version\s*=\s*['\"]([^'\"]+)", source)
    if version and version[1] != "1.0":
        return result("issues", "This adapter validates XML 1.0 only.", "Python Expat", "XML 1.0")
    try:
        dom = minidom.parseString(source)
    except (ExpatError, RecursionError, ValueError) as exc:
        return result("issues", str(exc), "Python Expat", "XML 1.0")
    mixed = any(any(n.nodeType in (Node.TEXT_NODE, Node.CDATA_SECTION_NODE) and n.nodeValue.strip() for n in node.childNodes)
                for node in dom.getElementsByTagName("*"))
    preserved = any(node.hasAttribute("xml:space") for node in dom.getElementsByTagName("*"))
    formatted = None
    if not mixed and not preserved:
        for node in list(dom.getElementsByTagName("*")):
            for child in list(node.childNodes):
                if child.nodeType == Node.TEXT_NODE and not child.nodeValue.strip():
                    node.removeChild(child).unlink()
        try:
            preview = dom.toprettyxml(indent="  ")
        except RecursionError:
            preview = ""
        formatted = (preview if not source.lstrip("\ufeff").startswith("<?xml") else source.split("?>",1)[0]+"?>"+preview[preview.index("?>")+2:]) if preview and len(preview) <= 2*LIMIT else None
    return result("pass", "XML is well-formed with matching tags. No XSD or application behavior was checked."
                  + (" Formatting was withheld because text or xml:space may carry meaning." if formatted is None
                     else " Indentation preview only; review whether whitespace can matter to your application."),
                  "Python Expat", "XML 1.0", formatted)

def go_source(source, wanted):
    root = Path(os.environ.get("ProgramFiles",Path.home()))
    folders = [*cached_binaries("go",wanted), root/"Go/bin/go.exe"]
    chosen, actual, known = choose(executables("TTP_GO_BIN","GOROOT","go",folders), "version", wanted,
                                   lambda text: (re.search(r"\bgo(\d+\.\d+(?:\.\d+)?)\b",text) or [None,None])[1])
    if not chosen:
        return result("missing","No matching Go SDK. Detected: "+(", ".join(known) or "none"),"gofmt")
    go=Path(chosen[0])
    if not go.is_absolute():
        go=Path(shutil.which(str(go)) or str(go))
    formatter=go.with_name("gofmt.exe" if os.name=="nt" else "gofmt")
    if not formatter.is_file():
        return result("missing","gofmt is not beside the detected Go executable. Set GOROOT or TTP_GO_BIN.","gofmt",actual)
    with tempfile.TemporaryDirectory(prefix="ttp-go-lint-") as tmp:
        r=subprocess.run([str(formatter)],cwd=tmp,input=source,text=True,encoding="utf-8",
                         errors="replace",capture_output=True,timeout=20)
    if r.returncode:
        return result("issues",r.stderr.strip()[-4200:],"gofmt",actual)
    return result("pass","Go syntax accepted. Formatting preview only; this did not build or execute the code.","gofmt",actual,r.stdout)

def lint(language, version, source, *, install=False):
    if language not in LANGUAGES or version not in [v for v, _ in LANGUAGES[language][1]]:
        return result("error", "Select a supported language and version.", "TestThisPuppy")
    if not isinstance(source, str) or not source.strip() or len(source.encode("utf-8")) > LIMIT:
        return result("error", "Paste nonempty code or data up to 128 KiB.", "TestThisPuppy")
    try:
        if language == "java":
            return java(source, version)
        if language == "python":
            return python(source, version)
        if language == "go":
            return go_source(source, version)
        if language == "sql":
            from lint_sql_engine import run
            return run(source, version, install=install)
        if language == "json":
            return json_value(source)
        if language == "xml":
            return xml_value(source)
        if language == "csharp":
            from lint_dotnet_engine import run
            return run(source, version)
        from lint_web_engine import run
        return run(language, source, version, install=install)
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        return result("error", str(exc), "Local lint adapter")
