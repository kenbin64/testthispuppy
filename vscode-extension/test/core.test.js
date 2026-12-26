'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const core = require('../core');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');

test('file request stays source-only; project must have two permissions', () => {
  const target = path.resolve('reviewed-fixture.js');
  assert.deepEqual(core.makeRequest('file', target).checks, ['code','quality']);
  assert.equal(core.makeRequest('file', target).trust, false);
  assert.throws(() => core.makeRequest('project', target, { workspaceTrusted:true }));
  assert.throws(() => core.makeRequest('project', target, { executionApproved:true }));
  const project = core.makeRequest('project', target, { workspaceTrusted:true, executionApproved:true });
  assert.equal(project.trust, true);
  assert.throws(() => core.makeRequest('project', target, {
    workspaceTrusted:true, executionApproved:true, checks:['arbitrary command']
  }));
});

test('Windows launcher uses a fixed script and rejects command expansion and UNC paths', () => {
  const spec = core.launcherSpec('C:\\Local Runner', 'C:\\Local Results\\request.json', 'C:\\Local Results\\result.json', 'win32');
  assert.equal(spec.file, 'powershell.exe');
  assert.equal(spec.env.TTP_VSCODE_REQUEST, 'C:\\Local Results\\request.json');
  assert.ok(!spec.args.join(' ').includes('Local Results'));
  for (const unsafe of ['\\\\server\\share', 'C:\\a&b', 'C:\\a%PATH%', 'relative', 'C:\\a\nfile'])
    assert.throws(() => core.localAbsolute(unsafe, 'win32'));
});

const request = core.makeRequest('file', path.resolve('sample.js'));
const hash = core.digest(Buffer.from('request'));
const good = { protocolVersion:1,done:true,exitCode:0,outcome:'passed_selected_checks',
  sourceTarget: request.target, requestSha256:hash,rows:[{status:'pass'}],passed:1,failed:0,
  skipped:0,review:0,behaviorTestsExecuted:false,scope:'No behavioral assertions executed' };

test('receipt ties outcome, exit code, target and SHA to exact request', () => {
  assert.equal(core.validateResult(good,{code:0},hash,request),good);
  for (const wrong of [
    {...good,done:false}, {...good,requestSha256:'fake'}, {...good,failed:1},
    {...good,skipped:1}, {...good,review:1}, {...good,behaviorTestsExecuted:true},
    {...good,rows:[{status:'review'}]}, {...good,sourceTarget:path.resolve('wrong.js')},
    {...good,outcome:'failed'}, {...good,exitCode:2}
  ]) assert.throws(() => core.validateResult(wrong,{code:0},hash,request));
  assert.throws(() => core.validateResult(good,{code:1},hash,request));
  assert.throws(() => core.validateResult(null,{code:0},hash,request));
});

test('actual incomplete and fail outcomes are distinct', () => {
  const review = {...good,exitCode:3,outcome:'incomplete',review:1,rows:[{status:'review'}]};
  const fail = {...good,exitCode:1,outcome:'failed',passed:0,failed:1,rows:[{status:'fail'}]};
  assert.equal(core.validateResult(review,{code:3},hash,request),review);
  assert.equal(core.validateResult(fail,{code:1},hash,request),fail);
  assert.match(core.summarize(review),/Incomplete \/ unverified.*review 1/);
  assert.match(core.summarize(fail),/Reported check failure.*failed 1/);
  assert.match(core.summarize(good),/No confirmed test execution/);
});

test('diagnostic location respects scope and actual reported lines', async () => {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(),'ttp-vscode-test-'));
  const file = path.join(dir,'sample.js');
  const another = path.join(dir,'other.js');
  await fs.writeFile(file,'const x=1;\n');
  await fs.writeFile(another,'const y=1;\n');
  const req = core.makeRequest('file', await fs.realpath(file));
  assert.equal(await core.findingLocation({source:another,line:1,status:'fail'},req),null);
  assert.equal(await core.findingLocation({source:file,status:'review'},req),null);
  assert.equal(await core.findingLocation({source:file,line:1,status:'skip'},req),null);
  assert.deepEqual(await core.findingLocation({source:file,line:1,column:3,status:'fail'},req),
    {file:await fs.realpath(file),line:0,column:2,reportedColumn:true});
  assert.equal((await core.findingLocation({source:file,line:1,status:'review'},req)).reportedColumn,false);
});

const blankCounts = Object.freeze({discovered:null,passed:null,failed:null,skipped:null,todo:null,cancelled:null});
function evidence(overrides={}) {
  return {executionStatus:'COMPLETED',verificationStatus:'VERIFIED',runner:'static',
    counts:{...blankCounts},confirmedTestsExecuted:false,reason:'Fixture evidence',...overrides};
}
function newer(rows, overrides={}) { return {...good,rows,verificationStatus:'VERIFIED',...overrides}; }
function row(status, executionEvidence) { return {status,name:'fixture',executionEvidence}; }

test('structured static verification never implies a test case', () => {
  const r=newer([row('pass',evidence())]);
  const item=core.rowPresentation(r.rows[0],r);
  assert.equal(item.icon,'pass');
  assert.match(item.label,/verified check \(not test cases\)/);
  assert.match(core.summarize(r,request),/Selected checks verified.*No confirmed test execution/);
  assert.doesNotMatch(core.summarize(r,request),/tests passed/i);
  const project=core.makeRequest('project',path.resolve('fixture'),{workspaceTrusted:true,executionApproved:true,checks:['unit']});
  assert.match(core.summarize(r,project),/Incomplete \/ unverified/);
});

test('native counts displayed verbatim: verified, skipped, failed, and unknown', () => {
  const completed=evidence({runner:'pytest',confirmedTestsExecuted:true,
    counts:{discovered:3,passed:3,failed:0,skipped:0,todo:null,cancelled:null}});
  const r=newer([row('pass',completed)],{behaviorTestsExecuted:true});
  const item=core.rowPresentation(r.rows[0],r);
  assert.equal(item.icon,'pass');
  assert.match(item.description,/passed 3.*todo unknown/);
  assert.match(item.detail,/Individual assertion execution confirmed: unknown/);
  assert.match(core.summarize(r),/1 evidence row\(s\) report confirmed test execution/);
  const partial=evidence({runner:'pytest',verificationStatus:'INCOMPLETE',confirmedTestsExecuted:true,
    counts:{discovered:3,passed:2,failed:0,skipped:1,todo:null,cancelled:null}});
  const a=newer([row('skip',partial)],{exitCode:3,outcome:'incomplete',verificationStatus:'INCOMPLETE',behaviorTestsExecuted:true});
  assert.notEqual(core.rowPresentation(a.rows[0],a).icon,'pass');
  assert.match(core.summarize(a),/Incomplete \/ unverified/);
  const failed=evidence({runner:'pytest',verificationStatus:'FAILED',confirmedTestsExecuted:true,
    counts:{discovered:3,passed:1,failed:1,skipped:1,todo:0,cancelled:0}});
  const b=newer([row('fail',failed)],{exitCode:1,outcome:'failed',verificationStatus:'FAILED',behaviorTestsExecuted:true});
  assert.equal(core.rowPresentation(b.rows[0],b).confirmedFailure,true);
  assert.match(core.rowPresentation(b.rows[0],b).label,/confirmed test failure/);
});

test('nonzero process exit alone never creates confirmed assertion or draft', () => {
  const failed=evidence({runner:'npm',verificationStatus:'UNVERIFIED',confirmedTestsExecuted:false});
  const r=newer([row('fail',failed)],{exitCode:1,outcome:'failed',verificationStatus:'FAILED'});
  const item=core.rowPresentation(r.rows[0],r);
  assert.equal(item.confirmedFailure,false);
  assert.equal(item.confirmedTestsExecuted,false);
  assert.notEqual(item.icon,'pass');
  assert.match(core.summarize(r),/Reported check failure.*No confirmed test execution/);
  for(const status of ['FAILED_TO_START','TIMED_OUT','BLOCKED','UNKNOWN']) {
    const problem=newer([row('review',evidence({runner:'node',executionStatus:status,verificationStatus:'UNVERIFIED'}))],
      {exitCode:3,outcome:'incomplete',verificationStatus:'UNVERIFIED'});
    assert.match(core.rowPresentation(problem.rows[0],problem).label,/not verified/);
    assert.equal(core.rowPresentation(problem.rows[0],problem).confirmedFailure,false);
  }
});

test('contradictory, absent, malformed and legacy evidence cannot turn green', () => {
  const samples=[
    row('pass',evidence({confirmedTestsExecuted:true})),
    row('pass',evidence({counts:{...blankCounts,passed:5}})),
    row('pass',evidence({counts:{...blankCounts,passed:2,failed:1},confirmedTestsExecuted:true})),
    row('pass',evidence({counts:{...blankCounts,skipped:1}})),
    row('pass',evidence({counts:{...blankCounts,passed:-1}})),
    row('pass',evidence({counts:{...blankCounts,passed:2,failed:0,skipped:0},confirmedTestsExecuted:true})),
    {status:'pass'}
  ];
  for(const sample of samples) {
    const r=newer([sample]);
    assert.notEqual(core.rowPresentation(sample,r).icon,'pass');
    assert.match(core.summarize(r),/Incomplete \/ unverified/);
  }
  assert.equal(core.rowPresentation(good.rows[0],good).icon,'warning');
  assert.match(core.summarize(good),/Legacy selected checks passed; structured evidence unavailable/);
  const source={status:'fail',locationKind:'source-diagnostic',source:'f.js',line:1};
  assert.equal(core.rowPresentation(source,good).confirmedFailure,true);
  assert.equal(core.rowPresentation({status:'fail'},good).confirmedFailure,false);
});

test('timeout can retain partial test evidence but not a green verification', () => {
  const timed=evidence({runner:'pytest',executionStatus:'TIMED_OUT',verificationStatus:'UNVERIFIED',
    confirmedTestsExecuted:true,counts:{discovered:5,passed:2,failed:0,skipped:null,todo:null,cancelled:null}});
  const t=newer([row('review',timed)],{exitCode:3,outcome:'incomplete',verificationStatus:'UNVERIFIED',behaviorTestsExecuted:true});
  const view=core.rowPresentation(t.rows[0],t);
  assert.equal(view.confirmedTestsExecuted,true);
  assert.equal(view.confirmedFailure,false);
  assert.notEqual(view.icon,'pass');
  assert.match(view.label,/timed out/);
  assert.match(core.summarize(t),/Incomplete \/ unverified/);
  const contradiction=newer([row('pass',evidence({runner:'pytest',confirmedTestsExecuted:true,
    counts:{...blankCounts,discovered:1,passed:3,failed:0}}))],{behaviorTestsExecuted:true});
  assert.notEqual(core.rowPresentation(contradiction.rows[0],contradiction).icon,'pass');
});
test('new detailed source findings inherit a corroborated source failure, not test execution', () => {
  const finding={status:'fail',kind:'finding',locationKind:'source-diagnostic',source:'fixture.js',line:1,name:'parse error'};
  const parent={status:'fail',kind:'code',executionEvidence:evidence({runner:'code',verificationStatus:'FAILED'})};
  const report=newer([parent,finding],{exitCode:1,outcome:'failed',verificationStatus:'FAILED'});
  const view=core.rowPresentation(finding,report);
  assert.equal(view.icon,'error');
  assert.equal(view.confirmedFailure,true);
  assert.equal(view.confirmedTestsExecuted,false);
  assert.match(view.label,/observed source diagnostic/);
  assert.notEqual(core.rowPresentation(finding,newer([finding])).icon,'error');
  const runner={status:'fail',kind:'unit',executionEvidence:evidence({runner:'npm',verificationStatus:'UNVERIFIED'})};
  assert.equal(core.rowPresentation(finding,newer([runner,finding])).confirmedFailure,false);
});