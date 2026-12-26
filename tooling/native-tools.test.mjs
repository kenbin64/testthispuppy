import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {profile,proposeTest,runApprovedTest,proposeLint,installApprovedLint,proposeLintRun,runApprovedLint} from './native-tools.mjs';
const tmp=()=>fs.mkdtempSync(path.join(os.tmpdir(),'ttp-native-profile-'));
const write=(file,data)=>{fs.mkdirSync(path.dirname(file),{recursive:true});fs.writeFileSync(file,typeof data==='string'?data:JSON.stringify(data));};
const pkg=(r,p)=>write(path.join(r,'package.json'),p);
function installed(r,name,version,bin){const d=path.join(r,'node_modules',...name.split('/'));write(path.join(d,'package.json'),{name,version,...(bin?{bin}: {})});if(bin)write(path.join(d,typeof bin==='string'?bin:Object.values(bin)[0]),'console.log("fixture only")');}
function lock(r,packages){write(path.join(r,'package-lock.json'),{lockfileVersion:3,packages:Object.fromEntries(Object.entries(packages).map(([n,version])=>['node_modules/'+n,{version}]))});}
test('detects Angular CLI and Vitest versions, preserves declared range and resolved versions',()=>{
 const r=tmp();pkg(r,{dependencies:{'@angular/core':'^20.0.0'},devDependencies:{'@angular/cli':'20.1.2',vitest:'^3.0.0'}});
 write(path.join(r,'angular.json'),{projects:{app:{architect:{test:{builder:'@angular/build:unit-test'}}}}});
 for(const [n,v] of Object.entries({'@angular/core':'20.1.2','@angular/cli':'20.1.2',vitest:'3.2.1'}))installed(r,n,v,n==='@angular/cli'?{ng:'bin/ng.js'}:undefined);
 lock(r,{'@angular/core':'20.1.2','@angular/cli':'20.1.2',vitest:'3.2.1'});
 const p=profile(r);assert.deepEqual(p.framework,['Angular']);assert.equal(p.packages.find(x=>x.name==='@angular/core').declared,'^20.0.0');assert.equal(p.packages.find(x=>x.name==='vitest').installed,'3.2.1');
 const plan=proposeTest(r);assert.equal(plan.runner,'@angular/cli');assert.deepEqual(plan.args.slice(-3),['test','app','--watch=false']);
});
test('Angular Karma configured, React native test script and React lock drift detected',()=>{
 const a=tmp();pkg(a,{dependencies:{'@angular/core':'19.2.1'},devDependencies:{'@angular/cli':'19.2.1',karma:'6.4.4'},scripts:{test:'ng test --watch=false'}});
 for(const [n,v] of Object.entries({'@angular/core':'19.2.1','@angular/cli':'19.2.1',karma:'6.4.4'}))installed(a,n,v);
 lock(a,{'@angular/core':'19.2.1','@angular/cli':'19.2.1',karma:'6.4.4'});write(path.join(a,'angular.json'),{projects:{app:{architect:{test:{builder:'@angular-devkit/build-angular:karma'}}}}});
 assert.equal(proposeTest(a).runner,'@angular/cli');
 const r=tmp();pkg(r,{dependencies:{react:'^19'},devDependencies:{vitest:'^3'},scripts:{test:'vitest run'}});installed(r,'react','19.2.0');installed(r,'vitest','3.2.1');lock(r,{react:'19.1.0',vitest:'3.2.1'});assert.equal(profile(r).packages.find(x=>x.name==='react').status,'lock-mismatch');assert.throws(()=>proposeTest(r),/lockfile/);
 lock(r,{react:'19.2.0',vitest:'3.2.1'});assert.equal(proposeTest(r).runner,'vitest');
});
test('missing runner, non-npm manager, and non-test project refuse false success',()=>{
 const r=tmp();pkg(r,{devDependencies:{jest:'^29'},scripts:{test:'jest'}});lock(r,{jest:'29.7.0'});assert.equal(profile(r).packages.find(x=>x.name==='jest').status,'locked-not-installed');assert.throws(()=>proposeTest(r),/not installed/);
 pkg(r,{packageManager:'pnpm@9.0.0',scripts:{test:'node --test'}});assert.throws(()=>proposeTest(r),/package manager/);
 pkg(r,{scripts:{test:'echo "Error: no test specified" && exit 1'}});assert.throws(()=>proposeTest(r),/No configured/);
});
test('real installed Node/npm executes local native fixture and rejects stale and invalid approval',()=>{
 const r=tmp();pkg(r,{scripts:{test:'node --test cart.test.cjs'}});write(path.join(r,'cart.test.cjs'),"const test=require('node:test'); const assert=require('node:assert/strict'); test('cart',()=>assert.equal(2*500,1000));");
 const p=proposeTest(r);assert.throws(()=>runApprovedTest(p,'wrong'),/approval/);
 const result=runApprovedTest(p,p.approvalSha256);
 assert.equal(result.exitCode,0,JSON.stringify(result));assert.equal(result.status,'runner-reported-pass',JSON.stringify(result));
 pkg(r,{scripts:{test:'node --test cart.test.cjs'},description:'changed'});assert.throws(()=>runApprovedTest(p,p.approvalSha256),/metadata changed/);
 write(path.join(r,'cart.test.cjs'),"const test=require('node:test');const assert=require('node:assert/strict');test('cart',()=>assert.equal(2*500,999));");
 const q=proposeTest(r);const bad=runApprovedTest(q,q.approvalSha256);assert.equal(bad.status,'runner-failed');
});
test('ordinary zero exit is not proof a test ran',()=>{
 const r=tmp();pkg(r,{scripts:{test:'echo 123'}});
 const p=proposeTest(r);const receipt=runApprovedTest(p,p.approvalSha256);
 assert.equal(receipt.status,'exit-zero-test-count-unverified',JSON.stringify(receipt));
});
test('exact lint cache approval and offline fixture installs once; reuses without project modifications',()=>{
 const r=tmp(),c=tmp();pkg(r,{name:'fixture',devDependencies:{eslint:'^9.0.0'}});const original=fs.readFileSync(path.join(r,'package.json'),'utf8');
 assert.throws(()=>proposeLint(r,'eslint','^9',c),/exact/);assert.throws(()=>proposeLint(r,'evil','1.0.0',c),/exact/);
 const p=proposeLint(r,'eslint','9.39.1',c);assert.equal(p.action,'lint-cache-install');assert.equal(fs.existsSync(p.prefix),false);assert.ok(p.args.includes('--ignore-scripts'));assert.ok(p.args.includes('eslint@9.39.1'));
 let called=0;const fake=p=>{called++;installed(p.prefix,'eslint','9.39.1',{eslint:'bin/eslint.js'});lock(p.prefix,{eslint:'9.39.1'});return {exitCode:0};};
 assert.throws(()=>installApprovedLint(p,'bad',{offlineMock:fake}),/approval/);assert.equal(called,0);
 const result=installApprovedLint(p,p.approvalSha256,{offlineMock:fake});assert.equal(result.status,'ready');assert.equal(result.installation,'offline-fixture');
 const reuse=proposeLint(r,'eslint','9.39.1',c);assert.equal(reuse.action,'reuse-cache');
 installApprovedLint(p,p.approvalSha256,{offlineMock:fake});assert.equal(called,1);
 assert.equal(fs.readFileSync(path.join(r,'package.json'),'utf8'),original);assert.equal(fs.existsSync(path.join(r,'node_modules')),false);
 const miss=proposeLint(r,'eslint','9.39.2',c);assert.equal(installApprovedLint(miss,miss.approvalSha256,{offlineMock:()=>({exitCode:0})}).status,'installation-unverified');
 installed(r,'eslint','9.39.1',{eslint:'bin/eslint.js'});assert.equal(proposeLint(r,'eslint','9.39.1',c).action,'reuse-project-tool');
});



test('approved pinned mock linter executes the selected config/source and checks native-shaped output',()=>{
 const r=tmp(),c=tmp();pkg(r,{name:'fixture',devDependencies:{eslint:'^9'}});
 const src=path.join(r,'source.js'), cfg=path.join(r,'eslint.config.js');
 write(src,'CLEAN');write(cfg,'fixture settings');
 const missing=proposeLint(r,'eslint','9.39.1',c);
 const fake=p=>{
   installed(p.prefix,'eslint','9.39.1',{eslint:'bin/eslint.cjs'});
   lock(p.prefix,{eslint:'9.39.1'});
   write(path.join(p.prefix,'node_modules','eslint','bin','eslint.cjs'),[
     "const fs=require('node:fs'); const path=require('node:path');",
     "const args=process.argv.slice(2); const source=args.at(-1); const config=args[args.indexOf('--config')+1];",
     "if(!path.isAbsolute(source)||!path.isAbsolute(config)||fs.readFileSync(config,'utf8')!=='fixture settings')process.exit(2);",
     "if(process.cwd()!==path.dirname(source)) process.exit(2);",
     "const content=fs.readFileSync(source,'utf8'); if(content==='INFRA'){ console.error('fixture infrastructure error');process.exit(2); }",
     "const errorCount=content==='BROKEN'?1:0;const ignored=content==='IGNORED';",
     "const messages=errorCount?[{ruleId:'mock-rule',severity:2,message:'mock defect',line:1,column:1}]:[];",
     "console.log(JSON.stringify([{filePath:source,ignored,errorCount,warningCount:0,messages}]));process.exit(errorCount?1:0);"
   ].join('\n'));return {exitCode:0};
 };
 const installedReceipt=installApprovedLint(missing,missing.approvalSha256,{offlineMock:fake});
 assert.equal(installedReceipt.installation,'offline-fixture');
 const p=proposeLintRun(r,'eslint','9.39.1',src,cfg,c);
 assert.equal(p.resolvedFrom,'reuse-cache');assert.ok(p.args.includes(cfg));assert.ok(!p.args.includes('--fix'));
 assert.throws(()=>runApprovedLint(p,'wrong'),/approval/);
 const clean=runApprovedLint(p,p.approvalSha256);assert.equal(clean.status,'native-lint-clean',JSON.stringify(clean));
 write(src,'BROKEN');assert.throws(()=>runApprovedLint(p,p.approvalSha256),/metadata changed/);
 const bad=proposeLintRun(r,'eslint','9.39.1',src,cfg,c);
 const finding=runApprovedLint(bad,bad.approvalSha256);assert.equal(finding.status,'native-lint-findings');assert.equal(finding.errors,1);
 write(src,'INFRA');const infra=proposeLintRun(r,'eslint','9.39.1',src,cfg,c);
 assert.equal(runApprovedLint(infra,infra.approvalSha256).status,'native-lint-error');
 write(src,'IGNORED');const ignore=proposeLintRun(r,'eslint','9.39.1',src,cfg,c);
 assert.equal(runApprovedLint(ignore,ignore.approvalSha256).status,'native-lint-unverified');
 assert.throws(()=>proposeLintRun(r,'eslint','9.39.1',path.join(c,'outside.js'),cfg,c));
});


test('approved project-local exact Stylelint version interprets native-shaped results from a mocked executable',()=>{
 const r=tmp(),c=tmp();pkg(r,{name:'css-fixture',devDependencies:{stylelint:'16.0.0'}});
 installed(r,'stylelint','16.0.0',{stylelint:'bin/stylelint.cjs'});lock(r,{stylelint:'16.0.0'});
 const src=path.join(r,'page.css'),cfg=path.join(r,'stylelint.config.cjs');
 write(src,'broken');write(cfg,'fixture config');
 write(path.join(r,'node_modules','stylelint','bin','stylelint.cjs'),[
   "const fs=require('node:fs'); const args=process.argv.slice(2);const source=args.at(-1);",
   "if(args[args.indexOf('--formatter')+1]!=='json')process.exit(78);",
   "const data=fs.readFileSync(source,'utf8');const warnings=data==='broken'?[{severity:'error',rule:'mock-css',text:'mock problem',line:1,column:1}]:[];",
   "console.error(JSON.stringify([{source,warnings,errored:warnings.length>0,parseErrors:[],invalidOptionWarnings:[]}]));process.exit(warnings.length?2:0);"
 ].join('\n'));
 const p=proposeLintRun(r,'stylelint','16.0.0',src,cfg,c);assert.equal(p.resolvedFrom,'reuse-project-tool');
 const result=runApprovedLint(p,p.approvalSha256);assert.equal(result.status,'native-lint-findings');assert.equal(result.errors,1);
 write(src,'ok');const q=proposeLintRun(r,'stylelint','16.0.0',src,cfg,c);assert.equal(runApprovedLint(q,q.approvalSha256).status,'native-lint-clean');
});

test('actual counterfeit npm TAP stdout and partial native cases never certify a pass',()=>{
 const r=tmp();
 const fake="# tests 1\n# suites 0\n# pass 1\n# fail 0\n# cancelled 0\n# skipped 0\n# todo 0\n# duration_ms 1";
 // Shell built-ins really emit the counterfeit lines, with no dependency on child PATH.
 const command=process.platform==='win32'?fake.split('\n').map(line=>'echo '+line).join('&&')
   :"printf '%s\\n' "+fake.split('\n').map(line=>"'"+line+"'").join(' ');
 pkg(r,{scripts:{test:command}});
 const plan=proposeTest(r);const receipt=runApprovedTest(plan,plan.approvalSha256);
 assert.equal(receipt.exitCode,0,JSON.stringify(receipt));
 assert.match(receipt.stdout,/# tests 1/);
 assert.equal(receipt.status,'exit-zero-test-count-unverified',JSON.stringify(receipt));
 const partial=tmp();
 pkg(partial,{scripts:{test:'node --test fixture.test.cjs'}});
 write(path.join(partial,'fixture.test.cjs'),"const {test}=require('node:test');test('pass',()=>{});test.skip('skip',()=>{});");
 const validPlan=proposeTest(partial);const partialReceipt=runApprovedTest(validPlan,validPlan.approvalSha256);
 assert.equal(partialReceipt.exitCode,0,JSON.stringify(partialReceipt));
 assert.match(partialReceipt.stdout,/# skipped 1/);
 assert.equal(partialReceipt.status,'exit-zero-test-count-unverified',JSON.stringify(partialReceipt));
});