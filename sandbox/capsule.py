"""Run owned API contracts and canned dependency responses in a Docker loopback-only capsule."""
import argparse
from datetime import datetime
import html
import http.client
import json
import os
from pathlib import Path
import re
import secrets
import socket
import subprocess
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from threading import Thread
from urllib.parse import parse_qs

APP, MOCK, LIMIT = 18080, 18081, 262144
PY_IMAGE = "python:3-slim"
PG_IMAGE = "postgres:16"
INSIDE_SPEC = "/tmp/ttp-spec.json"
INSIDE_SCRIPT = "/tmp/ttp-capsule.py"
METHODS = {"GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS"}
HEADERS = {"accept", "content-type"}
FLAG = "com.testthispuppy.capsule"

def require(condition, message):
    if not condition:
        raise ValueError(message)

def path_ok(path):
    return (isinstance(path, str) and re.fullmatch(r"/(?!/)[!-~]*", path)
            and "\\" not in path and "#" not in path)

def fields(value, allowed, label):
    require(isinstance(value, dict) and set(value) <= set(allowed.split()), "Invalid fields in " + label)

def request_shape(item):
    require(item.get("method") in METHODS and path_ok(item.get("path")), "Use a supported method and a relative /path.")
    headers = item.get("headers", {})
    require(isinstance(headers, dict) and all(k.lower() in HEADERS and isinstance(v, str)
            and re.fullmatch(r"[ -~]{1,512}", v) for k, v in headers.items()), "Unsupported or invalid request header.")
    require(not ("body" in item and "json" in item), "Use body or json, not both.")
    require("body" not in item or isinstance(item["body"], str), "body must be text.")

def spec_from(path):
    raw = Path(path).read_bytes()
    require(len(raw) <= LIMIT, "Contract is too large.")
    spec = json.loads(raw)
    fields(spec, "mocks cases mockHits", "contract")
    mocks, cases = spec.get("mocks", []), spec.get("cases", [])
    require(isinstance(mocks, list) and len(mocks) <= 100, "Use at most 100 mock routes.")
    require(isinstance(cases, list) and 0 < len(cases) <= 100, "Use 1 to 100 test cases.")
    keys = set()
    for item in mocks:
        fields(item, "method path status body json", "mock")
        request_shape(item)
        key = (item["method"], item["path"])
        require(key not in keys, "Duplicate mock route.")
        keys.add(key)
        check_status(item.get("status", 200))
    for item in cases:
        fields(item, "name method path headers body json expect", "case")
        request_shape(item)
        require(isinstance(item.get("name"), str) and 0 < len(item["name"]) <= 140, "Each case needs a name.")
        expected = item.get("expect", {})
        fields(expected, "status json bodyContains headerContains", "expect")
        check_status(expected.get("status"))
        require("bodyContains" not in expected or isinstance(expected["bodyContains"], str), "bodyContains must be text.")
        rh = expected.get("headerContains", {})
        require(isinstance(rh, dict) and all(isinstance(v, str) for v in rh.values()), "headerContains values must be text.")
    hits = spec.get("mockHits", [])
    require(isinstance(hits, list) and len(hits) <= 100, "Use at most 100 mock hit assertions.")
    for item in hits:
        fields(item, "method path count", "mock hit")
        request_shape(item)
        require((item["method"],item["path"]) in keys and type(item.get("count")) is int and item["count"] >= 0,
                "Mock hits require a configured route and a nonnegative count.")
    return spec

def check_status(status):
    require(type(status) is int and 200 <= status <= 599, "Use an explicit HTTP status from 200 to 599.")

def row(kind, name, passed, detail, millis=0):
    return dict(kind=kind, name=name, passed=passed, status="pass" if passed else "fail", detail=detail, millis=millis)

def payload(obj):
    if "json" in obj:
        return json.dumps(obj["json"], ensure_ascii=False).encode(), "application/json; charset=utf-8"
    return obj.get("body", "").encode(), "text/plain; charset=utf-8"

def exchange(port, method, path, headers=None, body=None):
    require(port in (APP, MOCK) and path_ok(path) and method in METHODS, "Invalid capsule request.")
    conn = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
    try:
        conn.request(method, path, body=body, headers=headers or {})
        response = conn.getresponse()
        data = response.read(LIMIT + 1)
        require(len(data) <= LIMIT, "Response larger than the configured limit.")
        return response.status, {k.lower(): v for k, v in response.getheaders()}, data
    finally:
        conn.close()

def server(handler, port):
    class Quiet(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def handle_route(self):
            self.connection.settimeout(8)
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if not 0 <= size <= LIMIT:
                    self.send_error(413)
                    return
                status, result = handler(self.command, self.path, self.headers, self.rfile.read(size))
            except (OSError, ValueError, http.client.HTTPException):
                status, result = 400, {"json": {"error": "Invalid test request"}}
            data, content_type = payload(result)
            if status in (204, 304):
                data = b""
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(data)

        do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = do_HEAD = do_OPTIONS = handle_route
    return HTTPServer(("127.0.0.1", port), Quiet)

def demo(method, path, headers, body):
    if method == "GET" and path == "/api/rates":
        status, _, raw = exchange(MOCK, "GET", "/rates")
        return status, {"json": json.loads(raw)}
    if method == "POST" and path == "/api/orders":
        data = (json.loads(body) if headers.get("Content-Type", "").startswith("application/json")
                else {k: v[0] for k, v in parse_qs(body.decode()).items()})
        if isinstance(data, dict) and isinstance(data.get("name"), str) and data["name"].strip():
            return 201, {"json": {"accepted": True}}
        return 400, {"json": {"error": "Name required"}}
    return 404, {"json": {"error": "No route"}}

def serve(spec, with_demo):
    routes = {(x["method"], x["path"]): x for x in spec.get("mocks", [])}
    counts = {}
    def mock(method, path, headers, body):
        if (method, path) == ("GET", "/__ttp_internal_mock_counts"):
            return 200, {"json": [[m, p, n] for (m, p), n in sorted(counts.items())]}
        key = method, path
        if key in routes:
            counts[key] = counts.get(key, 0) + 1
            return routes[key].get("status", 200), routes[key]
        return 404, {"json": {"error": "No configured mock"}}
    mock_server = server(mock, MOCK)
    if with_demo:
        app_server = server(demo, APP)
        Thread(target=app_server.serve_forever, daemon=True).start()
    mock_server.serve_forever()

def check_http(case):
    start = time.monotonic()
    try:
        raw, media = payload(case)
        headers = {k.lower(): v for k, v in case.get("headers", {}).items()}
        if "json" in case or "body" in case:
            headers.setdefault("content-type", media)
        status, received, body = exchange(APP, case["method"], case["path"], headers, raw or None)
        expected = case["expect"]
        failures = []
        if expected["status"] != status:
            failures.append("expected HTTP " + str(expected["status"]))
        if "bodyContains" in expected and expected["bodyContains"].encode() not in body:
            failures.append("body text did not match")
        if "json" in expected:
            try:
                if json.dumps(json.loads(body), sort_keys=True, allow_nan=False) != json.dumps(expected["json"], sort_keys=True, allow_nan=False):
                    failures.append("JSON did not match")
            except (UnicodeError, ValueError):
                failures.append("response was not valid JSON")
        for name, value in expected.get("headerContains", {}).items():
            if value not in received.get(name.lower(), ""):
                failures.append("expected header did not match")
        detail = "HTTP " + str(status) + (": " + "; ".join(failures) if failures else "; configured assertions matched")
        return row("http", case["name"], not failures, detail, int((time.monotonic() - start) * 1000))
    except (OSError, ValueError, http.client.HTTPException):
        return row("http", case["name"], False, "No valid bounded response from the owned test API.")

def inside_check(spec):
    if {p.name for p in Path("/sys/class/net").iterdir()} != {"lo"}:
        return [row("isolation", "Capsule network", False, "Refused: a non-loopback network interface is present.")]
    for port in (MOCK, APP):
        deadline = time.monotonic() + 30
        while True:
            try:
                with socket.create_connection(("127.0.0.1",port), timeout=1):
                    break
            except OSError:
                if time.monotonic() > deadline:
                    return [row("setup", "Capsule service", False, f"Internal port {port} was not ready.")]
                time.sleep(.2)
    rows = [row("isolation", "Capsule network", True, "Only the loopback interface is present; no host ports published.")]
    rows += [check_http(case) for case in spec["cases"]]
    if spec.get("mockHits"):
        status, _, raw = exchange(MOCK, "GET", "/__ttp_internal_mock_counts")
        require(status == 200, "Mock count endpoint was unavailable.")
        counts = {(m, p): n for m, p, n in json.loads(raw)}
        for item in spec["mockHits"]:
            count = counts.get((item["method"], item["path"]), 0)
            rows.append(row("mock", "Configured mock call count", count == item["count"],
                            f"Observed {count}; expected {item['count']}."))
    return rows

def docker(*args, timeout=45, data=None, check=True):
    result = subprocess.run(["docker", *args], input=data, capture_output=True, text=False, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError("Docker " + args[0] + " failed: " + result.stderr.decode(errors="replace").strip()[-600:])
    return result

def local_daemon():
    endpoint = os.environ.get("DOCKER_HOST")
    if not endpoint or os.environ.get("DOCKER_CONTEXT"):
        endpoint = docker("context", "inspect", "--format", "{{.Endpoints.docker.Host}}").stdout.decode().strip()
    require(endpoint.startswith(("unix://", "npipe://")), "Use a local Docker Unix socket or Windows pipe, not a remote daemon.")
    require(docker("info", "--format", "{{.OSType}}").stdout.strip() == b"linux", "Use Docker Linux containers.")

def host_run(options):
    raw_spec = Path(options.spec).resolve(strict=True)
    spec = spec_from(raw_spec)
    require(all(x["path"] != "/__ttp_internal_mock_counts" for x in spec.get("mocks", [])), "Mock path is reserved.")
    require(bool(options.demo) != bool(options.app_image), "Choose --demo or --app-image.")
    require(not options.app_image or options.trust_image, "Review the local app image and explicitly pass --trust-image.")
    require(not options.schema or options.postgres, "--schema requires --postgres.")
    if options.app_image:
        require(re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_./:@-]{0,255}", options.app_image), "Invalid local image reference.")
    local_daemon()
    token = "ttp-" + secrets.token_hex(8)
    anchor, app, db = (token + "-" + s for s in ("runner","app","db"))
    created = []
    rows = []
    def create(name, *args):
        result = docker("create", "--pull=never", "--name", name, "--label", FLAG+"="+token, *args)
        ident = result.stdout.decode().strip()
        require(re.fullmatch(r"[a-f0-9]{64}", ident), "Docker did not return a container ID.")
        created.append(ident)
        return ident
    protected = ("--security-opt", "no-new-privileges", "--pids-limit", "192", "--no-healthcheck")
    try:
        runner = create(anchor, "--network", "none", "--cap-drop", "ALL", *protected,
                        PY_IMAGE, "python", INSIDE_SCRIPT, "_serve_demo" if options.demo else "_serve")
        docker("cp", str(Path(__file__).resolve()), runner + ":" + INSIDE_SCRIPT)
        docker("cp", str(raw_spec), runner + ":" + INSIDE_SPEC)
        docker("start", runner)
        env = ["--env", f"PUPPY_HTTP_PORT={APP}", "--env", f"PUPPY_MOCK_URL=http://127.0.0.1:{MOCK}"]
        if options.postgres:
            password = secrets.token_hex(18)
            # Pass the credential through Docker CLI's environment, not in its arguments or stored reports.
            original = os.environ.get("POSTGRES_PASSWORD")
            os.environ["POSTGRES_PASSWORD"] = password
            try:
                instance = create(db, "--network", "container:"+runner, "--tmpfs", "/var/lib/postgresql/data",
                                  *protected, "--env", "POSTGRES_PASSWORD", "--env", "POSTGRES_DB=puppy", PG_IMAGE)
            finally:
                if original is None:
                    os.environ.pop("POSTGRES_PASSWORD", None)
                else:
                    os.environ["POSTGRES_PASSWORD"] = original
            docker("start", instance)
            deadline = time.monotonic() + 50
            while docker("exec", instance, "pg_isready", "-h", "127.0.0.1", "-U", "postgres", "-d", "puppy", check=False).returncode:
                require(time.monotonic() < deadline, "Disposable PostgreSQL did not become ready.")
                time.sleep(.5)
            if options.schema:
                schema = Path(options.schema).read_bytes()
                require(len(schema) <= LIMIT, "Schema is too large.")
                result = docker("exec", "-i", instance, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", "puppy",
                                data=schema, check=False)
                require(result.returncode == 0, "Disposable database schema failed to load.")
            rows.append(row("database", "Disposable PostgreSQL", True, "Started on capsule loopback with temporary storage and fresh credentials."))
            # Docker consumes DATABASE_URL from the environment for the owned app container.
            env += ["--env", "DATABASE_URL"]
        if options.app_image:
            original = os.environ.get("DATABASE_URL")
            if options.postgres:
                os.environ["DATABASE_URL"] = f"postgresql://postgres:{password}@127.0.0.1:5432/puppy"
            try:
                owned_app = create(app, "--network", "container:"+runner, "--cap-drop", "ALL", *protected,
                                   *env, options.app_image)
            finally:
                if original is None:
                    os.environ.pop("DATABASE_URL", None)
                else:
                    os.environ["DATABASE_URL"] = original
            docker("start", owned_app)
        result = docker("exec", runner, "python", INSIDE_SCRIPT, "_check", timeout=600)
        rows += json.loads(result.stdout)
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as exc:
        message = str(exc)
        rows.append(row("setup", "Isolated run", False, message))
    finally:
        failed = []
        for ident in reversed(created):
            for attempt in range(2):
                try:
                    result = docker("rm", "-f", "-v", ident, check=False)
                except (OSError, subprocess.SubprocessError):
                    continue
                if result.returncode == 0:
                    break
            else:
                failed.append(ident)
        rows.append(row("cleanup", "Remove capsule", not failed,
                        (f"Removed {len(created)} owned containers." if not failed else "Cleanup failed for owned IDs: " + ", ".join(failed))))
    return rows

def reports(out, rows):
    out.mkdir(parents=True, exist_ok=True)
    totals = {"passed": sum(r["passed"] for r in rows), "failed": sum(not r["passed"] for r in rows), "skipped": 0}
    (out/"report.json").write_text(json.dumps({"ranAt": datetime.now().isoformat(timespec="seconds"), "results": rows, **totals}, indent=2), encoding="utf-8")
    table = "".join("<tr>" + "".join("<td>"+html.escape(str(r[k]))+"</td>" for k in ("status","kind","name","detail")) + "</tr>" for r in rows)
    (out/"report.html").write_text('<!doctype html><html lang="en"><meta charset="utf-8"><title>TestThisPuppy capsule report</title>'
        '<h1>Isolated API checks</h1><table><thead><tr><th>Status</th><th>Type</th><th>Check</th><th>Details</th></tr></thead><tbody>'
        +table+"</tbody></table></html>",encoding="utf-8")
    for r in rows:
        print(r["status"].upper(), r["name"] + ":", r["detail"])
    print(out.resolve()/"report.html")

def main():
    if len(sys.argv) == 2 and sys.argv[1] in ("_serve", "_serve_demo", "_check"):
        spec = spec_from(INSIDE_SPEC)
        if sys.argv[1] == "_check":
            print(json.dumps(inside_check(spec)))
        else:
            serve(spec, sys.argv[1] == "_serve_demo")
        return 0
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--spec", required=True)
    parser.add_argument("--out", default="puppy-capsule-report")
    app = parser.add_mutually_exclusive_group(required=True)
    app.add_argument("--demo", action="store_true")
    app.add_argument("--app-image")
    parser.add_argument("--trust-image", action="store_true")
    parser.add_argument("--postgres", action="store_true")
    parser.add_argument("--schema")
    opts = parser.parse_args()
    try:
        rows = host_run(opts)
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as exc:
        rows = [row("setup", "Isolated run", False, str(exc))]
    reports(Path(opts.out), rows)
    return 0 if all(r["passed"] for r in rows) else 1

if __name__ == "__main__":
    sys.exit(main())
