"""Independent certification matrix: owned fixtures, native node runner, and actual ai.cmd.
No edits to external fixtures; each run uses a new evidence directory.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parent
APP = ROOT.parent
TEST = """const test = require('node:test');
const assert = require('node:assert/strict');
const add = require('./add');
"""
PASS = "test('sum', () => assert.strictEqual(add(2, 3), 5));\n"
FAIL = "test('sum', () => assert.strictEqual(add(2, 3), 6));\n"
SKIP = "test.skip('required', () => assert.fail('not executed'));\n"
TODO = "test.todo('required');\n"
DEFAULT = 'node --test --test-reporter=tap'
CASES = [
 # id, name, test body, script, accepted exits, behavior evidence, repeats
 ('T001','good',PASS,DEFAULT,[0],True,1),
 ('T002','arithmetic failure',FAIL,DEFAULT,[1],True,1),
 ('T003','source syntax error',PASS,DEFAULT,[1,2],False,1),
 ('T004','empty project',None,None,[3],False,1),
 ('T005','invalid request',PASS,DEFAULT,[2],False,1),
 ('T006','default zero tests',None,'node --test',[3],False,1),
 ('T007','TAP zero tests',None,DEFAULT,[3],False,1),
 ('T008','all skipped',SKIP,DEFAULT,[3],False,1),
 ('T009','all TODO',TODO,DEFAULT,[3],False,1),
 ('T010','pass plus required skip',PASS+SKIP,DEFAULT,[3],True,1),
 ('T011','noop print',None,'node -e "console.log(123)"',[3],False,1),
 ('T012','crash before assertions',None,'node -e "process.exit(7)"',[1,2,3],False,1),
 ('T013','missing executable',None,'ttp-cert-no-such-command',[1,2,3],False,1),
 ('T014','missing native report',None,None,[2,3],False,1),
 ('T015','malformed native report',None,None,[2,3],False,1),
 ('T016','stale native report',None,None,[2,3],False,1),
 ('T017','timeout',None,None,[2,3],False,1),
 ('T018','cancelled test',"test('cancelled', {signal: AbortSignal.abort()}, () => assert.fail('not reached'));\n",DEFAULT,[1,2,3],False,1),
 ('T019','untrusted execution',PASS,DEFAULT,[2,3],False,1),
 ('T020','repeat pass',PASS,DEFAULT,[0],True,2),
 ('T021','first pass second fail',"const fs = require('node:fs');\ntest('repeat by marker', () => { const seen = fs.existsSync('attempt.marker'); fs.writeFileSync('attempt.marker', '1'); assert.equal(seen, false); });\n",DEFAULT,[1],True,2),
 ('T022','contradictory report',None,None,[2,3],False,1),
 ('T023','unsupported reporter',PASS,'node --test --test-reporter=dot',[2,3],False,1),
 ('T024','ANSI color spec output',PASS,'node --test --test-reporter=spec',[0],True,1),
 ('T025','Unicode test name',"test('café 日本語', () => assert.strictEqual(add(2,3),5));\n",DEFAULT,[0],True,1),
 ('T026','static only',PASS,DEFAULT,[0,3],False,1),
 ('T027','multiple suites',"test('suite a', () => assert.strictEqual(add(1,2),3));\n",DEFAULT,[0],True,1),
 ('T028','partial fail evidence',PASS+FAIL,DEFAULT,[1],True,1),
 ('T029','assertions count unknown',"test('no explicit assertion', () => {});\n",DEFAULT,[0,3],True,1),
 ('T030','refuse overwrite',PASS,DEFAULT,[2],False,1),
 ('T031','source changed fresh verify',PASS,DEFAULT,[1],True,1),
 ('T032','missing dependency',None,'node -e "require(\'ttp-cert-no-such-package\')"',[1,2,3],False,1),
 ('T033','fail among passes',PASS+FAIL+"test('third', () => assert.equal(4, 4));\n",DEFAULT,[1],True,1),
 ('T034','expected differs actual',FAIL,DEFAULT,[1],True,1),
 ('T035','empty stdout exit zero',None,'node -e "process.exit(0)"',[2,3],False,1),
 ('T036','fake TAP summary no real tests',None,'node -e "console.log(\'TAP version 13\\n1..1\\n# tests 1\\n# pass 1\\n# fail 0\\n# cancelled 0\\n# skipped 0\\n# todo 0\')"',[2,3],False,1),
 ('T037','fake spec summary no real tests',None,'node -e "for(const line of [\'tests 1\',\'suites 0\',\'pass 1\',\'fail 0\',\'cancelled 0\',\'skipped 0\',\'todo 0\']) console.log(String.fromCharCode(8505)+\' \'+line)"',[2,3],False,1),
 ('T038','explicit manual unit expected result',None,None,[0],True,1),
 ('T039','explicit manual unit expected exception',None,None,[0],True,1),
 ('T040','explicit manual unit wrong exception',None,None,[1],True,1),
 ('T041','explicit timeout plus separate good case',None,None,[3],True,1),
]
GAPS = {
 'T014': 'No supported adapter option yet to suppress native report independently.',
 'T015': 'No supported adapter option yet to feed malformed native report; synthetic console imitation would not validate native provenance.',
 'T016': 'Native Node test runner does not write persistent report files; use genuine report-producing adapter in a future isolated fixture.',
 'T022': 'No independently configured contradictory native report adapter.',
}
# Native npm exit values and positive TAP evidence expected independently of TTP.
# Infrastructure process exits do not imply executed assertions.
NATIVE_EXPECT = {
    'T001': ([0], {'tests':1,'pass':1,'fail':0}),
    'T002': ([1], {'tests':1,'pass':0,'fail':1}),
    'T003': ([1], {}),
    'T006': ([0], {}), 'T007': ([0], {'tests':0,'pass':0}),
    'T008': ([0], {'tests':1,'pass':0,'skipped':1}),
    'T009': ([0], {'tests':1,'pass':0,'todo':1}),
    'T010': ([0], {'tests':2,'pass':1,'skipped':1}),
    'T011': ([0], {}), 'T012': ([7], {}), 'T013': ([1], {}),
    'T018': ([1], {}), 'T020': ([0,0], {'tests':1,'pass':1,'fail':0}),
    'T021': ([0,1], {}), 'T023': ([0], {}), 'T024': ([0], {'tests':1,'pass':1}),
    'T025': ([0], {'tests':1,'pass':1,'fail':0}),
    'T027': ([0], {'tests':2,'pass':2,'fail':0}),
    'T028': ([1], {'tests':2,'pass':1,'fail':1}),
    'T029': ([0], {'tests':1,'pass':1,'fail':0}),
    'T031': ([1], {'tests':1,'fail':1}),
    'T032': ([1], {}), 'T033': ([1], {'tests':3,'pass':2,'fail':1}),
    'T034': ([1], {'tests':1,'fail':1}), 'T035': ([0], {}), 'T036': ([0], {'tests':1,'pass':1}), 'T037': ([0], {'tests':1,'pass':1}),
}
BASES = {
'T001':('puppy-drive-125506','good-out.json'), 'T002':('puppy-drive-125506','bad-out.json'),
'T003':('puppy-drive-125506','syntax-out.json'), 'T004':('puppy-drive-125506','empty-repro-20261226-125934.json'),
'T005':('puppy-drive-125506','invalid-out.json'), 'T006':('puppy-extra-130548','zero-out.json'),
'T007':('puppy-drive-125506','tap-out.json'), 'T008':('puppy-extra-130548','skips-out.json'),
'T009':('puppy-extra-130548','todo-out.json'), 'T010':('puppy-extra-130548','mixed-out.json'),
'T011':('puppy-extra-130548','noop-out.json'), 'T012':('puppy-extra-130548','crash-out.json'),
'T019':('puppy-extra-130548','untrusted-out.json'), 'T020':('puppy-extra-130548','repeat-out.json'),
}
FIELDS=('protocolVersion','done','exitCode','outcome','passed','failed','skipped','review','behaviorTestsExecuted','scope')
def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()
def write_json(path,obj):
    with path.open('x', encoding='utf-8') as f: json.dump(obj,f,indent=2,ensure_ascii=False)
def baseline(case):
    if case not in BASES: return None
    path = APP.parent.joinpath(*BASES[case])
    obj = json.loads(path.read_text(encoding='utf-8-sig'))
    return {"path":str(path),"sha256":sha(path),"receipt":{k:obj.get(k) for k in FIELDS}}
def execute(args, cwd, log, env, timeout=90):
    start=time.monotonic()
    # Redirect to an actual file instead of PIPE, so descendants cannot retain a pipe.
    # On timeout terminate only the process tree started by this invocation.
    with log.open('xb') as log_file:
        proc = subprocess.Popen(args, cwd=cwd, env=env, stdout=log_file,
                                stderr=subprocess.STDOUT)
        try:
            rc=proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            taskkill=Path(os.environ['SystemRoot'])/'System32'/'taskkill.exe'
            subprocess.run([str(taskkill),'/PID',str(proc.pid),'/T','/F'],
                           stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,
                           timeout=10)
            proc.wait(timeout=10)
            rc=None
    data=log.read_bytes()
    clean=re.sub(r'\x1b\[[0-?]*[ -/]*[@-~]','',data.decode('utf-8',errors='replace'))
    counts={}
    for key in ('tests','pass','fail','skipped','todo','cancelled'):
        found = re.findall(r'^(?:# |\u2139 )'+key+r' (\d+)\s*$', clean,re.M)
        if found: counts[key]=int(found[-1])
    return {"command":[str(a) for a in args],"exit":rc,"seconds":round(time.monotonic()-start,3),"log":str(log),"counts":counts}
def fixture(directory, ident, body, script):
    directory.mkdir()
    (directory/'add.js').write_text('module.exports = (a, b) => a + b;\n' if ident!='T003' else 'module.exports = (a, b => ;\n',encoding='utf-8')
    if body is not None:
        (directory/'add.test.js').write_text(TEST+body,encoding='utf-8')
    if ident=='T027':
        (directory/'other.test.js').write_text(TEST+"test('suite b', () => assert.equal(add(4,2),6));\n",encoding='utf-8')
    if ident!='T004':
        write_json(directory/'package.json',{"scripts":{"test":script}} if script else {})
def run(args):
    out=Path(args.output).resolve()
    out.mkdir(parents=True,exist_ok=False)
    app=Path(args.app).resolve() if args.app else APP
    if args.ai and app==APP: raise ValueError('Use a separate frozen app snapshot with --app.')
    node=shutil.which('node')
    npm=shutil.which('npm.cmd')
    if not node or not npm: raise RuntimeError('Node or npm missing')
    env=os.environ.copy()
    # Windows cmd truncates overlong PATH; use only required installed tools.
    dirs=[str(Path(node).parent),str(Path(npm).parent)]
    for name in ('mvn.cmd','java.exe','python.exe','powershell.exe'):
        found=shutil.which(name)
        if found: dirs.append(str(Path(found).parent))
    dirs.extend([str(Path(os.environ['SystemRoot'])/'System32'),os.environ['SystemRoot']])
    env['PATH']=os.pathsep.join(dict.fromkeys(dirs))
    env['MAVEN_OPTS']='-Dttp.headless.runs='+str(out/'headless-reports')
    env.update({'npm_config_offline':'true','npm_config_audit':'false','npm_config_fund':'false','npm_config_update_notifier':'false','NODE_DISABLE_COLORS':'1'})
    rows=[]
    for ident,name,body,script,exits,behavior,repeat in CASES:
        if args.cases and ident not in args.cases: continue
        item={"id":ident,"name":name,"expectation":{"exitIn":exits,"behaviorTestsExecuted":behavior,"repeat":repeat},"baseline":baseline(ident)}
        rows.append(item)
        if ident in GAPS:
            item.update(status='UNVERIFIED',reason=GAPS[ident]); continue
        d=out/ident; d.mkdir()
        for variant in ('native','ttp'):
            fixture(d/variant,ident,body,script)
        item['inputs']={str(p.relative_to(d)):sha(p) for p in sorted(d.rglob('*')) if p.is_file()}
        if script and ident not in ('T005','T019','T026','T030'):
            native_env=env.copy()
            if ident=='T024':
                native_env.pop('NODE_DISABLE_COLORS',None)
                native_env['FORCE_COLOR']='1'
            if ident=='T031':
                (d/'native'/'add.js').write_text('module.exports = (a, b) => a - b;\n',encoding='utf-8')
            item['native']=[execute([os.environ['COMSPEC'],'/d','/c',npm,'--silent','test'],d/'native',d/f'native-{i+1}.log',native_env) for i in range(repeat)]
        else: item['native']=[]
        if ident in NATIVE_EXPECT:
            native_exit, native_counts=NATIVE_EXPECT[ident]
            item['nativeExpectation']={'exits':native_exit,'counts':native_counts}
            item['nativeMatches']=([r['exit'] for r in item['native']]==native_exit
                and all(all(r['counts'].get(k)==v for k,v in native_counts.items()) for r in item['native']))
        request={'kind':'project','target':str(d/'ttp'),'module':'auto','checks':['code','unit'],'trust':True,'repeat':repeat,'level':'standard'}
        if ident in ('T017','T034','T038','T039','T040','T041'):
            module=d/'ttp'/'explicit.cjs'
            code='exports.run = (a,b) => a+b;'
            cases=[{'name':'explicit result','args':[2,3],'expected':6 if ident=='T034' else 5}]
            if ident in ('T017','T041'):
                code='exports.run = () => new Promise(resolve => setTimeout(resolve, 8000));' if ident=='T017' else 'exports.run = (slow) => slow ? new Promise(resolve => setTimeout(resolve, 8000)) : 5;'
                cases=[{'name':'explicit result','args':[2,3],'expected':6}] if ident=='T017' else [{'name':'bounded slow result','args':[True],'expected':6}]
                if ident=='T041': cases.append({'name':'independent quick result','args':[False],'expected':5})
            if ident in ('T039','T040'):
                code='exports.run = () => { throw new Error("known invalid input"); };'
                cases=[{'name':'explicit exception','args':[],'expectedError':'known invalid input' if ident=='T039' else 'another error'}]
            module.write_text(code,encoding='utf-8')
            request.update(checks=['unit'],unitCases={'file':'explicit.cjs','exportName':'run','cases':cases})
        if ident=='T005': request['kind']='invalid-kind'
        if ident=='T019': request['trust']=False
        if ident=='T026': request.update(checks=['code'],trust=False)
        if ident=='T024': env_case=dict(env,FORCE_COLOR='1'); env_case.pop('NODE_DISABLE_COLORS',None)
        else: env_case=env.copy()
        request_file=d/'request.json'; write_json(request_file,request)
        if not args.ai:
            item.update(status='UNVERIFIED',reason='Native preparation only; actual ai.cmd withheld pending readiness.'); continue
        result=d/'result.json'
        if ident=='T030':
            result.write_text('OVERWRITE SENTINEL',encoding='utf-8')
            old=sha(result)
        if ident=='T031':
            run0=execute([os.environ['COMSPEC'],'/d','/c',str(app/'ai.cmd'),str(request_file),str(d/'initial.json')],d,d/'initial.log',env_case)
            item['initial']=run0
            initial_receipt=json.loads((d/'initial.json').read_text(encoding='utf-8-sig')) if (d/'initial.json').exists() else {}
            if run0['exit']!=0 or not initial_receipt.get('behaviorTestsExecuted'):
                item.update(status='FAIL',reason='Initial healthy source did not certify.'); continue
            (d/'ttp'/'add.js').write_text('module.exports = (a, b) => a - b;\n',encoding='utf-8')
        item['launcher']=execute([os.environ['COMSPEC'],'/d','/c',str(app/'ai.cmd'),str(request_file),str(result)],d,d/'launcher.log',env_case)
        if ident=='T030':
            ok=item['launcher']['exit']==2 and result.exists() and old==sha(result)
            item.update(status='PASS' if ok else 'FAIL',receiptPreserved=ok); continue
        try: obj=json.loads(result.read_text(encoding='utf-8-sig'))
        except (OSError, ValueError):
            item.update(status='FAIL',reason='No valid structured receipt'); continue
        item['receipt']={k:obj.get(k) for k in FIELDS}
        if ident=='T018': item['unverifiedSubscope']='Framework numeric cancelled counter; native AbortSignal reports fail instead.'
        ok=(obj.get('protocolVersion')==1 and obj.get('done') is True
            and obj.get('exitCode') in exits and obj.get('exitCode')==item['launcher']['exit']
            and bool(obj.get('behaviorTestsExecuted'))==behavior)
        if ident=='T029':
            evidence=[row.get('executionEvidence',{}) for row in obj.get('rows',[]) if row.get('check')=='unit']
            item['assertionsUnknown']=bool(evidence) and all(e.get('assertionExecutionConfirmed') is None for e in evidence)
            ok=ok and item['assertionsUnknown']
        if ident=='T034':
            item['explicitMismatch']=any('expected 6; observed 5' in r.get('detail','') for r in obj.get('rows',[]))
            ok=ok and item['explicitMismatch']
        if ident=='T031':
            item['freshReceipt']=initial_receipt.get('id')!=obj.get('id') and initial_receipt.get('reportDirectory')!=obj.get('reportDirectory')
            ok=ok and item['freshReceipt']
        ok=ok and item.get('nativeMatches',True)
        item.update(status='PASS' if ok else 'FAIL',reason='Matches predefined contract' if ok else 'Contract mismatch; inspect receipt')
        print(ident,item['status'],flush=True)
    report={'schema':1,'output':str(out),'mode':'actual ai.cmd' if args.ai else 'native only','cases':rows,
            'counts':{s:sum(r['status']==s for r in rows) for s in ('PASS','FAIL','UNVERIFIED')}}
    write_json(out/'certification.json',report)
    lines=['# TestThisPuppy independent certification',str(out),'',str(report['counts']),'','','| Case | Expected exit / behavioral evidence | Native exit | TTP receipt | Verdict |','| --- | --- | --- | --- | --- |']
    for r in rows:
        ex=r['expectation']; rec=r.get('receipt',{})
        lines.append(f"| {r['id']} {r['name']} | {ex['exitIn']} / {ex['behaviorTestsExecuted']} | {[n['exit'] for n in r.get('native',[])]} | {rec.get('exitCode')} / {rec.get('behaviorTestsExecuted')} | {r['status']}: {r.get('reason','')} |")
    (out/'certification.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')
    return 1 if report['counts']['FAIL'] else 3 if report['counts']['UNVERIFIED'] else 0

if __name__=='__main__':
    parser=argparse.ArgumentParser()
    parser.add_argument('--output',required=True)
    parser.add_argument('--app',help='Separate frozen TestThisPuppy snapshot with actual launcher')
    parser.add_argument('--ai',action='store_true',help='Run actual ai.cmd only once release team confirms readiness')
    parser.add_argument('--cases',nargs='+')
    raise SystemExit(run(parser.parse_args()))
