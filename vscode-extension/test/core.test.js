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
  assert.match(core.summarize(review),/Incomplete \/ review.*review 1/);
  assert.match(core.summarize(fail),/Observed check failure.*failed 1/);
  assert.match(core.summarize(good),/Source-only evidence; no behavior verified/);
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
