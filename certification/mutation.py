"""Small independent mutation exercise, never touches production code."""
import argparse
import json
import os
from pathlib import Path
import shutil
from certify import execute, sha, write_json

SOURCE = """exports.add = (a,b) => a+b;
exports.less = (a,b) => a<b;
exports.allowed = n => n>=18;
exports.increment = state => { state.count += 1; return state.count; };
"""
TEST = """const test = require('node:test');
const assert = require('node:assert/strict');
const calc = require('./calc');
test('addition', () => assert.equal(calc.add(2,3),5));
test('ordered comparator', () => assert.equal(calc.less(1,2),true));
test('boundary age', () => assert.equal(calc.allowed(18),true));
test('state update', () => {const state={count:0}; calc.increment(state); assert.equal(state.count,1);});
"""
MUTATIONS = [
 ('M001','add becomes subtract','a+b','a-b','DETECTED'),
 ('M002','reverse comparator','a<b','a>b','DETECTED'),
 ('M003','boundary inclusive becomes exclusive','n>=18','n>18','DETECTED'),
 ('M004','remove state update','state.count += 1;','/* missing update */','DETECTED'),
 ('M005','equivalent commutative addition','a+b','b+a','EQUIVALENT_BY_CONSTRUCTION'),
 ('M006','out-of-suite behavior above age threshold','n>=18','n===18','SURVIVED'),
 ('M007','invalid syntax','a+b','a+;','INVALID'),
]
def main():
    p=argparse.ArgumentParser()
    p.add_argument('--output',required=True)
    out=Path(p.parse_args().output).resolve()
    out.mkdir(parents=True,exist_ok=False)
    node=shutil.which('node')
    if not node: raise RuntimeError('Node is required')
    tests_hash=None
    rows=[]
    for ident,name,before,after,expected in [('BASE','baseline','','','BASELINE_PASS')]+MUTATIONS:
        d=out/ident
        d.mkdir()
        if before and SOURCE.count(before)!=1: raise RuntimeError('Ambiguous mutation')
        src=SOURCE.replace(before,after,1) if before else SOURCE
        (d/'calc.js').write_text(src,encoding='utf-8')
        test=d/'calc.test.js'
        test.write_text(TEST,encoding='utf-8')
        if tests_hash is None: tests_hash=sha(test)
        if sha(test)!=tests_hash: raise RuntimeError('Assertion changed')
        r=execute([node,'--check','calc.js'],d,d/'syntax.log',os.environ.copy(),timeout=10)
        run=execute([node,'--test','--test-reporter=tap','calc.test.js'],d,d/'test.log',os.environ.copy(),timeout=20) if r['exit']==0 else None
        if r['exit']!=0:
            observed='INVALID'
        elif run['exit']==0 and run['counts'].get('pass')==4:
            observed='EQUIVALENT_BY_CONSTRUCTION' if ident=='M005' else 'BASELINE_PASS' if ident=='BASE' else 'SURVIVED'
        elif run['exit']==1 and run['counts'].get('fail',0)>0:
            observed='DETECTED'
        else: observed='UNVERIFIED'
        rows.append({'id':ident,'mutation':name,'expected':expected,'actual':observed,'match':observed==expected,'sourceSha256':sha(d/'calc.js'),'assertionsSha256':tests_hash,'syntax':r,'test':run})
    baseline=rows[0]['match']
    counts={s:sum(r['actual']==s for r in rows[1:]) for s in ('DETECTED','SURVIVED','INVALID','EQUIVALENT_BY_CONSTRUCTION','UNVERIFIED')}
    report={'baselinePassed':baseline,'counts':counts,'rows':rows}
    write_json(out/'mutation.json',report)
    (out/'mutation.md').write_text('# Controlled synthetic mutation assessment\n\n'+str(counts)+'\n\n'+'\n'.join(f"- {r['id']} {r['mutation']}: {r['actual']} (expected {r['expected']})" for r in rows)+'\n\nThis small fixture does not establish an application-wide mutation score. Equivalence is limited to the stated numeric fixture construction.\n',encoding='utf-8')
    print(json.dumps(counts))
    return 0 if baseline and all(r['match'] for r in rows) else 1
if __name__=='__main__': raise SystemExit(main())
