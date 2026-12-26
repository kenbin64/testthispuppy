"""Owned local HTTP/API and browser acceptance through the actual frozen ai.cmd.
No production targets; fresh loopback origin; no external subresources.
"""
import argparse
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
import json
import os
from pathlib import Path
import shutil
from threading import Thread
from urllib.request import urlopen
from certify import execute, write_json, APP

HTML="""<!doctype html><meta charset="utf-8"><title>Local cart test</title>
<input id="quantity" type="text"><button id="save" onclick="document.getElementById('total').textContent=Number(document.getElementById('quantity').value)*5">Total</button>
<output id="total"></output>"""
class LocalHandler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path=='/cart':
            body=b'{"quantity":3,"total":15}'
            self.send_response(200)
            self.send_header('Content-Type','application/json')
        elif self.path=='/':
            body=HTML.encode('utf-8')
            self.send_response(200)
            self.send_header('Content-Type','text/html; charset=utf-8')
            self.send_header('Content-Security-Policy',"default-src 'none'; script-src 'unsafe-inline'; connect-src 'none'")
        else:
            self.send_error(404); return
        self.send_header('Content-Length',str(len(body)))
        self.end_headers()
        self.wfile.write(body)
    def log_message(self,*args): pass

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--app',required=True)
    parser.add_argument('--output',required=True)
    parser.add_argument('--driver',required=True)
    args=parser.parse_args()
    app=Path(args.app).resolve()
    if app==APP or not (app/'ai.cmd').is_file():
        raise RuntimeError('Use frozen runner snapshot')
    driver=Path(args.driver).resolve(strict=True)
    if not driver.is_file(): raise RuntimeError('Need installed ChromeDriver')
    out=Path(args.output).resolve()
    out.mkdir(parents=True,exist_ok=False)
    fixture=out/'fixture'; fixture.mkdir()
    (fixture/'index.html').write_text(HTML,encoding='utf-8')
    env=os.environ.copy()
    dirs=[]
    for x in ('node','npm.cmd','mvn.cmd','java.exe','powershell.exe'):
        path=shutil.which(x)
        if path: dirs.append(str(Path(path).parent))
    dirs.extend([str(Path(os.environ['SystemRoot'])/'System32'),os.environ['SystemRoot']])
    env['PATH']=os.pathsep.join(dict.fromkeys(dirs))
    env['SE_OFFLINE']='true'
    env['MAVEN_OPTS']='-Dttp.headless.runs='+str(out/'headless-reports')+' "-Dwebdriver.chrome.driver='+str(driver)+'"'
    server=ThreadingHTTPServer(('127.0.0.1',0),LocalHandler)
    thread=Thread(target=server.serve_forever,daemon=True); thread.start()
    url=f'http://127.0.0.1:{server.server_port}'
    rows=[]
    try:
        with urlopen(url+'/cart',timeout=3) as response:
            observed=json.load(response)
            assert response.status==200 and observed=={'quantity':3,'total':15}
        write_json(out/'independent-api-receipt.json',{'expected':{'quantity':3,'total':15},'observed':observed})
        steps='action | target | value\nopen | / |\ntype | id=quantity | 3\nclick | id=save |\nexpect-text | id=total | 15'
        checks=[
            ('API-green','api',{'url':url,'cases':[{'name':'total','method':'GET','path':'/cart','expectedStatus':200,'expectedJson':{'quantity':3,'total':15}}]},0,True),
            ('API-red','api',{'url':url,'cases':[{'name':'wrong total','method':'GET','path':'/cart','expectedStatus':200,'expectedJson':{'quantity':3,'total':99}}]},1,True),
            ('BROWSER-green','browser',{'url':url,'steps':steps},0,True),
            ('BROWSER-red','browser',{'url':url,'steps':steps.replace('| 15','| 99')},1,True),
            ('BROWSER-map','browser-map',{'url':url},3,False),
        ]
        for ident,check,spec,want,behavior in checks:
            d=out/ident; d.mkdir()
            request={'kind':'project','target':str(fixture),'trust':True,'checks':[check],('browser' if check=='browser-map' else check):spec}
            req=d/'request.json'; result=d/'result.json'
            write_json(req,request)
            called=execute([os.environ['COMSPEC'],'/d','/c',str(app/'ai.cmd'),str(req),str(result)],d,d/'launcher.log',env,timeout=90)
            try:
                receipt=json.loads(result.read_text(encoding='utf-8-sig'))
            except (OSError,ValueError):
                rows.append({'id':ident,'status':'FAIL','reason':'No valid receipt','launcher':called}); continue
            got=receipt.get('exitCode')
            ok=(got==want and called['exit']==want and receipt.get('behaviorTestsExecuted') is behavior and receipt.get('done') is True)
            rows.append({'id':ident,'expectedExit':want,'actualExit':got,'expectedBehavior':behavior,'actualBehavior':receipt.get('behaviorTestsExecuted'),'status':'PASS' if ok else 'FAIL','launcher':called,'receipt':str(result),'rows':receipt.get('rows',[])})
            print(ident,rows[-1]['status'],flush=True)
    finally:
        server.shutdown(); server.server_close(); thread.join(3)
    write_json(out/'adapters.json',{'scope':'actual local API and separate headless browser through ai.cmd, no desktop launch','cases':rows})
    return 0 if all(r['status']=='PASS' for r in rows) else 1
if __name__=='__main__': raise SystemExit(main())
