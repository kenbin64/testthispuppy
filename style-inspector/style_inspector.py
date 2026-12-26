"""Local, reversible CSS preview using a dedicated Selenium Chrome session."""
import argparse
import json
import os
import re
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import urlsplit

# A narrow property list intentionally excludes CSS capable of URL loading,
# script-like legacy behavior, custom properties and raw CSS text.
PROPERTIES = tuple(sorted({
    "color", "background-color", "border-color", "border-top-color", "border-bottom-color",
    "border-left-color", "border-right-color", "border-width", "border-style", "border-radius",
    "outline-color", "outline-width", "outline-style", "outline-offset", "box-shadow",
    "width", "height", "min-width", "max-width", "min-height", "max-height", "box-sizing",
    "padding", "padding-top", "padding-right", "padding-bottom", "padding-left",
    "margin", "margin-top", "margin-right", "margin-bottom", "margin-left", "gap",
    "row-gap", "column-gap", "display", "visibility", "opacity", "overflow",
    "overflow-x", "overflow-y", "text-align", "text-decoration", "text-transform",
    "font-size", "font-weight", "font-style", "font-family", "line-height",
    "letter-spacing", "word-spacing", "white-space", "vertical-align", "flex-direction",
    "flex-wrap", "justify-content", "align-items", "align-content", "align-self",
    "flex-grow", "flex-shrink", "flex-basis", "order", "grid-template-columns",
    "grid-template-rows", "grid-column", "grid-row", "object-fit", "aspect-ratio"
}))
LOCAL = {"127.0.0.1", "localhost", "::1"}
MAX_STEPS = 100


def validate_url(url):
    try:
        p = urlsplit(url)
        port = p.port
    except ValueError as exc:
        raise ValueError("Invalid test URL.") from exc
    if (p.scheme not in {"http", "https"} or p.hostname not in LOCAL
            or not port or p.username or p.password or any(c in url for c in "\\\r\n\t ")):
        raise ValueError("Use a literal loopback HTTP(S) test URL with explicit port, e.g. http://127.0.0.1:8000/.")
    return (p.scheme, p.hostname, port)


def validate_selector(selector):
    if (not isinstance(selector, str) or not selector.strip() or len(selector) > 300
            or re.search(r"[{};@<>\\\r\n\t]", selector)
            or "/*" in selector or "*/" in selector or "::" in selector or "," in selector):
        raise ValueError("Use one ordinary CSS selector, without rule text, escapes, pseudo-elements or selector lists.")
    return selector.strip()


def validate_declaration(prop, value, important=False):
    if not isinstance(prop, str) or prop not in PROPERTIES:
        raise ValueError("Unsupported CSS property; choose a property listed by inspect.")
    if (not isinstance(value, str) or not value.strip() or len(value) > 300
            or re.search(r"[{};@<>\\\r\n\t]", value)
            or re.search(r"/\*|\*/|!\s*important|\b(?:url|image-set|image|element|paint|expression|attr|var)\s*\(", value, re.I)):
        raise ValueError("CSS value is empty, includes rule syntax, or could reference another resource.")
    if type(important) is not bool:
        raise ValueError("important must be true or false.")
    return prop, value.strip(), important


class DenyExternal(BaseHTTPRequestHandler):
    """A local reject-only proxy. Chrome bypasses it only for loopback URLs."""
    def _deny(self):
        self.send_error(403, "External network blocked by local style inspector")
    do_CONNECT = do_GET = do_POST = do_PUT = do_DELETE = do_HEAD = do_OPTIONS = do_PATCH = _deny
    def log_message(self, *_):
        pass


class LocalChrome:
    def __init__(self, driver_path, chrome_path, headed=False):
        from selenium import webdriver
        from selenium.webdriver.chrome.options import Options
        from selenium.webdriver.chrome.service import Service
        # Never invoke Selenium Manager to fetch a driver. User supplies local paths.
        driver_path, chrome_path = Path(driver_path), Path(chrome_path)
        if not driver_path.is_file() or not chrome_path.is_file():
            raise ValueError("Specify existing local Chrome and ChromeDriver executables.")
        self.proxy = ThreadingHTTPServer(("127.0.0.1", 0), DenyExternal)
        self.proxy.daemon_threads = True
        threading.Thread(target=self.proxy.serve_forever, daemon=True).start()
        options = Options()
        options.binary_location = str(chrome_path.resolve())
        for arg in ("--no-first-run", "--no-default-browser-check", "--disable-background-networking",
                    "--disable-component-update", "--disable-sync", "--mute-audio",
                    "--disable-quic", "--window-size=1200,800",
                    "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost, EXCLUDE 127.0.0.1, EXCLUDE [::1]",
                    "--proxy-server=http://127.0.0.1:" + str(self.proxy.server_port),
                    "--proxy-bypass-list=localhost;127.0.0.1;[::1]"):
            options.add_argument(arg)
        # ChromeDriver uses a temporary profile, not the user's browser.
        if not headed:
            options.add_argument("--headless=new")
        try:
            self.driver = webdriver.Chrome(service=Service(str(driver_path.resolve())), options=options)
            self.driver.set_page_load_timeout(20)
            self.driver.set_script_timeout(10)
        except Exception:
            self.proxy.shutdown()
            self.proxy.server_close()
            raise

    def close(self):
        try:
            self.driver.quit()
        finally:
            self.proxy.shutdown()
            self.proxy.server_close()


# Scripts below are fixed program logic. Input is passed via arguments, never
# concatenated into JavaScript, and external page scripts cannot direct the CLI.
SELECT = """const matches = document.querySelectorAll(arguments[0]);
if (matches.length !== 1) return {count: matches.length};
const e = matches[0];
return {count: 1, element: e, tag: e.tagName.toLowerCase()};"""
INSPECT = """const e=arguments[0], names=arguments[1], c=getComputedStyle(e);
const computed={}, inline={};
for(const p of names){computed[p]=c.getPropertyValue(p);
const v=e.style.getPropertyValue(p); if(v) inline[p]={value:v,priority:e.style.getPropertyPriority(p)};}
return {tag:e.tagName.toLowerCase(), inlineAttribute:e.getAttribute('style'),
computed, inline, rect:{x:e.getBoundingClientRect().x,y:e.getBoundingClientRect().y,
width:e.getBoundingClientRect().width,height:e.getBoundingClientRect().height}};"""
SET = """const e=arguments[0], p=arguments[1], v=arguments[2], priority=arguments[3];
if(!CSS.supports(p,v)) return {valid:false};
e.style.setProperty(p,v,priority);
return {valid:true,value:e.style.getPropertyValue(p),priority:e.style.getPropertyPriority(p)};"""
RESTORE = """const e=arguments[0], original=arguments[1];
if(original === null) e.removeAttribute('style'); else e.setAttribute('style',original);
return e.getAttribute('style');"""


class Inspector:
    def __init__(self, driver, url, output):
        self.driver = driver
        self.origin = validate_url(url)
        self.url = url
        self.output = Path(output)
        self.output.mkdir(parents=True, exist_ok=False)
        self.element = self.selector = self.original = None
        self.changes = {}
        self.counter = 0
        self.driver.get(url)
        self.guard()

    def guard(self):
        if validate_url(self.driver.current_url) != self.origin:
            raise RuntimeError("Browser navigated away from the authorized origin.")

    def snap(self, label):
        self.guard()
        self.counter += 1
        file = self.output / f"{self.counter:03d}-{label}.png"
        if not self.driver.save_screenshot(str(file)):
            raise RuntimeError("Screenshot capture failed.")
        return file.name

    def select(self, selector):
        self.guard()
        selector = validate_selector(selector)
        if self.element is not None:
            self.restore()
        result = self.driver.execute_script(SELECT, selector)
        if result["count"] != 1:
            raise ValueError(f"Selector must match exactly one element; matched {result['count']}.")
        self.element = result["element"]
        self.selector = selector
        self.original = self.inspect()["inlineAttribute"]
        self.changes = {}
        return {"selector": selector, "snapshot": self.inspect(), "screenshot": self.snap("before")}

    def inspect(self):
        self.guard()
        if self.element is None:
            raise RuntimeError("Select an element first.")
        return self.driver.execute_script(INSPECT, self.element, list(PROPERTIES))

    def set(self, prop, value, important=False):
        self.guard()
        prop, value, important = validate_declaration(prop, value, important)
        if self.element is None:
            raise RuntimeError("Select an element first.")
        before = self.inspect()
        observed = self.driver.execute_script(SET, self.element, prop, value, "important" if important else "")
        if not observed["valid"] or not observed["value"]:
            raise ValueError(f"Chrome rejected value for {prop}.")
        self.changes.pop(prop, None)
        self.changes[prop] = {"value": value, "important": important}
        after = self.inspect()
        return {"property": prop, "requested": value, "appliedInline": observed["value"],
                "beforeComputed": before["computed"][prop], "afterComputed": after["computed"][prop],
                "snapshot": after, "screenshot": self.snap("after")}

    def restore(self):
        self.guard()
        if self.element is None:
            return {"restored": False, "reason": "No element selected."}
        actual = self.driver.execute_script(RESTORE, self.element, self.original)
        if actual != self.original:
            raise RuntimeError("Exact inline style restoration did not match.")
        self.changes = {}
        return {"restored": True, "snapshot": self.inspect(), "screenshot": self.snap("restored")}

    def export(self):
        self.guard()
        if self.element is None or not self.changes:
            raise RuntimeError("Make a preview change before exporting.")
        # Revalidate output grammar. No application source is ever changed.
        selector = validate_selector(self.selector)
        declarations = [f"  {p}: {v}{' !important' if important else ''};"
                        for p, v, important in
                        (validate_declaration(k, d["value"], d["important"]) for k, d in self.changes.items())]
        out = self.output / f"proposal-{self.counter:03d}.css"
        duplicate = 1
        while out.exists() or out.with_suffix(".json").exists():
            duplicate += 1
            out = self.output / f"proposal-{self.counter:03d}-{duplicate}.css"
        with out.open("x", encoding="utf-8", newline="\n") as f:
            f.write("/* Proposed CSS only. Review cascade/specificity and test before applying. */\n")
            f.write(selector + " {\n" + "\n".join(declarations) + "\n}\n")
        snapshot = self.inspect()
        evidence = {"url": self.url, "selector": selector, "changes": self.changes.copy(),
                    "declarationOrder": list(self.changes),
                    "expectedComputed": {p: snapshot["computed"][p] for p in self.changes}}
        manifest = out.with_suffix(".json")
        with manifest.open("x", encoding="utf-8") as f:
            json.dump(evidence, f, indent=2)
        return {"proposal": out.name, "manifest": manifest.name, "appliedToSource": False,
                "changes": self.changes.copy()}

    def command(self, obj):
        if not isinstance(obj, dict):
            raise ValueError("Command must be a JSON object.")
        action = obj.get("action")
        if action == "select":
            return self.select(obj.get("selector"))
        if action == "inspect":
            return {"snapshot": self.inspect()}
        if action == "set":
            return self.set(obj.get("property"), obj.get("value"), obj.get("important", False))
        if action == "restore":
            return self.restore()
        if action == "export":
            return self.export()
        if action == "quit":
            return {"quit": True}
        raise ValueError("Unknown action. Use select, inspect, set, restore, export or quit.")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", required=True)
    parser.add_argument("--driver", required=True, help="Installed local ChromeDriver executable")
    parser.add_argument("--chrome", required=True, help="Installed local Chrome executable")
    parser.add_argument("--output", required=True, help="New directory for screenshots/proposals/results")
    parser.add_argument("--trust", action="store_true", help="I authorize opening this reviewed local test app")
    parser.add_argument("--headed", action="store_true", help="Show separate Chrome window")
    parser.add_argument("--plan", help="JSON array of commands. Without it, accept commands as JSON lines.")
    args = parser.parse_args(argv)
    if not args.trust:
        parser.error("Explicit --trust is required. Use an authorized local test copy.")
    validate_url(args.url)
    if Path(args.output).exists():
        parser.error("Output directory must be new.")
    plan = None
    if args.plan:
        plan = json.loads(Path(args.plan).read_text(encoding="utf-8-sig"))
        if not isinstance(plan, list) or not 1 <= len(plan) <= MAX_STEPS:
            parser.error("Plan must contain 1 to 100 commands.")
    browser = inspector = None
    receipt = {"scope": "loopback CSS preview only", "commands": [], "finalRestore": None,
               "outcome": "incomplete"}
    try:
        browser = LocalChrome(args.driver, args.chrome, args.headed)
        inspector = Inspector(browser.driver, args.url, args.output)
        commands = iter(plan) if plan is not None else (json.loads(line) for line in sys.stdin if line.strip())
        for count, cmd in enumerate(commands):
            if count >= MAX_STEPS:
                raise ValueError("Command limit reached.")
            try:
                result = inspector.command(cmd)
                row = {"action": cmd.get("action"), "ok": True, "result": result}
            except Exception as exc:
                row = {"action": cmd.get("action") if isinstance(cmd, dict) else None,
                       "ok": False, "error": str(exc).split("\n", 1)[0]}
            receipt["commands"].append(row)
            print(json.dumps(row), flush=True)
            if not row["ok"] and plan is not None:
                break
            if row.get("result", {}).get("quit"):
                break
        receipt["outcome"] = "complete" if receipt["commands"] and all(r["ok"] for r in receipt["commands"]) else "not-complete"
    except Exception as exc:
        receipt["error"] = str(exc).split("\n", 1)[0]
        receipt["outcome"] = "not-complete"
    finally:
        if inspector and inspector.element is not None:
            try:
                receipt["finalRestore"] = inspector.restore()
            except Exception as exc:
                receipt["finalRestore"] = {"restored": False, "error": str(exc).split("\n", 1)[0]}
                receipt["outcome"] = "not-complete"
        if browser:
            browser.close()
        output = Path(args.output)
        if output.is_dir():
            with (output / "receipt.json").open("x", encoding="utf-8") as f:
                json.dump(receipt, f, indent=2)
    return 0 if receipt["outcome"] == "complete" else 1


if __name__ == "__main__":
    sys.exit(main())
