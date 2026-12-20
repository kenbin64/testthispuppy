"""Loopback-only snippet lint form. Submitted source is not stored, executed or uploaded."""
import argparse
from html import escape
from http.server import BaseHTTPRequestHandler, HTTPServer
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
from urllib.parse import parse_qs

from lint_core import LANGUAGES, lint, result
from lint_runtime_install import cached_binaries, install, publish_runtime

WEB = {"html", "css", "javascript", "typescript", "jsx", "tsx", "scss", "less"}

def local_run(language, version, source, *, download=False):
    answer = lint(language, version, source)
    needs_format = language in WEB and "Format preview requires local Prettier" in answer.get("detail","")
    if answer["status"] != "missing" and not (download and needs_format):
        return answer
    for binary in cached_binaries(language, version):
        if language in WEB or language in {"java", "csharp", "python", "go"}:
            publish_runtime(language, binary)
            answer = lint(language, version, source)
            if answer["status"] != "missing" and not (download and language in WEB and "Format preview requires local Prettier" in answer.get("detail","")):
                return answer
    if not download:
        return answer
    if language=="sql":
        return lint(language,version,source,install=True)
    try:
        if language in WEB:
            node = os.environ.get("TTP_NODE_BIN") or shutil.which("node")
            if not node and os.environ.get("NODE_HOME"):
                home = Path(os.environ["NODE_HOME"])
                name = "node.exe" if os.name == "nt" else "node"
                node = next((p for p in [home/name,home/"bin"/name] if p.is_file()),None)
            if not node:
                install(language,version)
            return lint(language,version,source,install=True)
        if language not in {"java","csharp","python","go"}:
            return answer
        message = install(language,version)
        answer = lint(language,version,source)
        answer["detail"] = message+"\n"+answer["detail"]
        return answer
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        return result("error","Local setup did not complete: "+str(exc),"Local tool installer")

def page(token, language="javascript", version="auto", source="", answer=None):
    lang_options = "".join('<option value="'+k+'"'+(" selected" if k==language else "")+">"+escape(label)+"</option>"
                           for k,(label,_) in LANGUAGES.items())
    version_options = "".join('<option value="'+v+'"'+(" selected" if v==version else "")+">"+escape(label)+"</option>"
                              for v,label in LANGUAGES[language][1])
    output = ""
    if answer:
        status = answer.get("status","error")
        title = {"pass":"Syntax accepted","issues":"Review these issues","missing":"Tooling needed","error":"Could not run"}.get(status,"Result")
        actual = answer.get("actual_version","")
        proof = escape(str(answer.get("tool",""))) + (" · "+escape(str(actual)) if actual else "")
        output = '<section class="result" aria-live="polite"><h2>'+title+'</h2><p class="tool">'+proof+'</p><pre>'+escape(str(answer.get("detail","")))+'</pre>'
        diag = answer.get("diagnostics") or []
        if diag and isinstance(diag,list):
            output += "<ul>"+"".join("<li>"+escape(str(item))+"</li>" for item in diag[:30])+"</ul>"
        if isinstance(answer.get("formatted"),str):
            output += '<label for="formatted">Formatting preview (does not change your file)</label><textarea readonly id="formatted" rows="10">'+escape(answer["formatted"])+'</textarea>'
        output += "</section>"
    button = ('<button type="submit" name="action" value="install" class="secondary">Download required local tools and run</button>'
              if answer and language not in {"xml","json"} and (answer.get("status")=="missing" or
                 (language in WEB and "Format preview requires local Prettier" in answer.get("detail",""))) else "")
    return f"""<!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>TestThisPuppy local lint</title>
<style>
*{{box-sizing:border-box}}body{{margin:0;background:#101722;color:#eef4fb;font:16px/1.55 system-ui,sans-serif}}
main{{max-width:980px;margin:auto;padding:24px 18px 50px}}h1,h2{{line-height:1.2}}h1{{margin:.35em 0}}h2{{margin:.2em 0}}
p{{margin:.45em 0}}.muted,.tool{{color:#c4d2e3}}section,form{{padding:18px;border:1px solid #45566e;border-radius:14px;background:#192535;margin-top:18px}}
.choices{{display:grid;grid-template-columns:1fr 1fr;gap:12px}}label{{display:block;font-weight:700;margin:.4em 0}}
select,textarea{{width:100%;background:#f7fbff;color:#132035;border:2px solid #7c94ae;border-radius:7px;padding:10px}}
textarea,pre{{font:14px/1.5 ui-monospace,Consolas,monospace}}textarea{{resize:vertical;tab-size:4}}
pre{{white-space:pre-wrap;overflow-wrap:anywhere;background:#101722;border-radius:8px;padding:12px}}
button{{padding:10px 14px;color:#071925;background:#80e5e1;border:0;border-radius:7px;font-weight:750;margin:10px 8px 0 0}}
button.secondary{{background:#ffdd9b}}button:focus-visible,textarea:focus-visible,select:focus-visible{{outline:3px solid #ffdd9b;outline-offset:3px}}
small{{display:block;margin-top:8px}}@media(max-width:560px){{.choices{{grid-template-columns:1fr}}}}
</style><script src="/ui.js" defer></script></head><body><main>
<p class="muted">TestThisPuppy · local developer tools</p><h1>Paste code. Run lint.</h1>
<p>Choose a language and version. See syntax diagnostics and a formatting preview where supported. The pasted code never runs.</p>
<form action="/lint" method="post" autocomplete="off"><input type="hidden" name="token" value="{escape(token)}">
<div class="choices"><div><label for="language">Language</label><select name="language" id="language">{lang_options}</select></div>
<div><label for="version">Language / tool version</label><select name="version" id="version">{version_options}</select></div></div>
<label for="source">Code or data</label><textarea id="source" name="source" rows="16" maxlength="131072" spellcheck="false" required>{escape(source)}</textarea>
<button type="submit" name="action" value="run">Run lint</button>{button}
<small id="progress" class="muted" aria-live="polite">Installed tools are detected first. Downloads are optional and local. A parser result is not a behavioral test.</small></form>{output}</main></body></html>"""

def js():
    versions = json.dumps({k:v for k,(_,v) in LANGUAGES.items()})
    return ("const versions = "+versions+";\n"
            "const language=document.querySelector('#language'), version=document.querySelector('#version');\n"
            "language.addEventListener('change',()=>{version.replaceChildren(...versions[language.value].map(([v,label])=>new Option(label,v)));});\n"
            "document.querySelector('form').addEventListener('submit',e=>{document.querySelector('#progress').textContent = e.submitter?.value==='install' ? 'Installing approved local tools. This can take a few minutes.' : 'Checking locally…';});\n")

def create_server(port=7781):
    token = secrets.token_urlsafe(24)
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*args):
            pass

        def respond(self,status,text,kind="text/html; charset=utf-8"):
            body=text.encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type",kind)
            self.send_header("Content-Length",str(len(body)))
            self.send_header("Cache-Control","no-store")
            self.send_header("X-Content-Type-Options","nosniff")
            self.send_header("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'")
            self.end_headers()
            self.wfile.write(body)

        def check_host(self):
            if self.headers.get("Host")!=f"127.0.0.1:{self.server.server_port}":
                self.respond(403,"Use the loopback address.")
                return False
            return True

        def do_GET(self):
            if not self.check_host():
                return
            if self.path=="/":
                self.respond(200,page(token))
            elif self.path=="/ui.js":
                self.respond(200,js(),"text/javascript; charset=utf-8")
            else:
                self.respond(404,"No local route.")

        def do_POST(self):
            self.connection.settimeout(10)
            if not self.check_host():
                return
            try:
                size=int(self.headers.get("Content-Length","0"))
                if self.path!="/lint" or self.headers.get_content_type()!="application/x-www-form-urlencoded":
                    self.respond(415,"Use the local lint form.")
                    return
                if not 0<size<=1024*1024:
                    self.respond(413,"Pasted source is too large.")
                    return
                parsed=parse_qs(self.rfile.read(size).decode("utf-8"),keep_blank_values=True,strict_parsing=True,
                                max_num_fields=6,errors="strict")
                if set(parsed)!={"token","language","version","source","action"} or any(len(x)!=1 for x in parsed.values()):
                    raise ValueError("Invalid form fields.")
                values={k:v[0] for k,v in parsed.items()}
                if not secrets.compare_digest(token.encode(),values["token"].encode()):
                    self.respond(403,"Use the local lint form.")
                    return
                language,version,source=values["language"],values["version"],values["source"]
                if language not in LANGUAGES or version not in [v for v,_ in LANGUAGES[language][1]] or values["action"] not in {"run","install"}:
                    raise ValueError("Invalid language or version.")
                answer=local_run(language,version,source,download=values["action"]=="install")
                self.respond(200,page(token,language,version,source,answer))
            except (OSError,UnicodeError,ValueError):
                self.respond(400,"Invalid local lint form.")
    return HTTPServer(("127.0.0.1",port),Handler)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port",type=int,default=7781)
    args=parser.parse_args()
    with create_server(args.port) as server:
        print(f"TestThisPuppy local lint: http://127.0.0.1:{server.server_port}/",flush=True)
        server.serve_forever()

if __name__=="__main__":
    main()
