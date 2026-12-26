"""Combine nonoverlapping acceptance shards without changing evidence or expectations."""
import argparse
import json
from pathlib import Path
from certify import sha, write_json

def main():
    p=argparse.ArgumentParser()
    p.add_argument('--output', required=True)
    p.add_argument('reports', nargs='+')
    args=p.parse_args()
    out=Path(args.output).resolve()
    out.mkdir(parents=True,exist_ok=False)
    cases={}
    provenance=[]
    for filename in args.reports:
        path=Path(filename).resolve(strict=True)
        report=json.loads(path.read_text(encoding='utf-8-sig'))
        if report.get('mode')!='actual ai.cmd':
            raise ValueError('Expected actual launcher report, not native-only preparation')
        provenance.append({'path':str(path),'sha256':sha(path)})
        for item in report['cases']:
            ident=item['id']
            if ident in cases: raise ValueError('Duplicate scenario across shards: '+ident)
            if item.get('status') not in ('PASS','FAIL','UNVERIFIED'):
                raise ValueError('Missing status: '+ident)
            cases[ident]=item
    rows=[cases[k] for k in sorted(cases)]
    counts={s:sum(r['status']==s for r in rows) for s in ('PASS','FAIL','UNVERIFIED')}
    report={'sourceReports':provenance,'counts':counts,'cases':rows}
    write_json(out/'combined.json',report)
    lines=['# Combined acceptance',str(counts),'','| Case | Verdict | Actual exit | Behavioral execution |','| --- | --- | --- | --- |']
    for r in rows:
        receipt=r.get('receipt',{})
        lines.append(f"| {r['id']} {r['name']} | {r['status']} | {receipt.get('exitCode',r.get('launcher',{}).get('exit'))} | {receipt.get('behaviorTestsExecuted')} |")
    (out/'combined.md').write_text('\n'.join(lines)+'\n',encoding='utf-8')
    print(json.dumps(counts))
    return 1 if counts['FAIL'] else 3 if counts['UNVERIFIED'] else 0
if __name__=='__main__': raise SystemExit(main())
