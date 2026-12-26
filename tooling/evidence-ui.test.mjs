import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';
const html=fs.readFileSync(new URL('../puppy/src/main/resources/web/index.html',import.meta.url),'utf8');
const hosted=fs.readFileSync(new URL('../puppy/src/main/resources/web/hosted.js',import.meta.url),'utf8');
function extract(text,start,end){const a=text.indexOf(start); const b=text.indexOf(end,a); assert.ok(a>=0&&b>a);return text.slice(a,b);}
const ctx=vm.createContext({});
vm.runInContext(extract(html,'function explicitBehavior(row)','function reportRows(report)'),ctx);
vm.runInContext(extract(hosted,'function displayStatus(item)','function renderReport(result)'),ctx);
const check=(fn,value)=>{ctx.item=value;return vm.runInContext(fn+'(item)',ctx)};
const row=(status,verificationStatus,confirmedTestsExecuted,counts)=>({check:'unit',kind:'unit',status,executionEvidence:{runner:'Node',executionStatus:'COMPLETED',verificationStatus,confirmedTestsExecuted,counts}});
test('legacy process success is readable but not verified behavioral evidence',()=>{
 const x={check:'unit',kind:'unit',status:'pass',passed:true};
 assert.equal(check('presentationStatus',x),'review');
 assert.equal(check('explicitBehavior',x),false);
 assert.equal(check('displayStatus',x),'UNVERIFIED');
 assert.equal(check('displayStatus',{kind:'skip',passed:true}),'SKIP');
 assert.equal(check('displayStatus',{kind:'review',passed:false}),'REVIEW');
});
test('new evidence distinguishes native case execution and partial coverage',()=>{
 let x=row('pass','INCOMPLETE',true,{discovered:2,passed:1,failed:0,skipped:1,todo:0,cancelled:0});
 assert.equal(check('explicitBehavior',x),true);
 assert.equal(check('presentationStatus',x),'review');
 assert.equal(check('displayStatus',x),'INCOMPLETE');
 assert.equal(check('presentationStatus',row('pass','VERIFIED',true,{passed:1})),'pass');
 assert.equal(check('presentationStatus',row('fail','UNVERIFIED',false,null)),'fail');
});
test('unknown counts stay unknown, never silently replaced by zero',()=>{
 const e={runner:'Node',executionStatus:'COMPLETED',verificationStatus:'UNVERIFIED',confirmedTestsExecuted:false,counts:{discovered:null,passed:null,failed:null,skipped:null,todo:null,cancelled:null}};
 const text=check('nativeEvidenceText',e);
 assert.match(text,/discovered: unknown/); assert.match(text,/passed: unknown/); assert.match(text,/Assertion coverage: unknown/);
 assert.equal(check('explicitBehavior',{kind:'browser-assertion',status:'pass'}),true);
});
test('both full scripts parse',()=>{
 const inline=[...html.matchAll(/<script(?: [^>]*)?>([\s\S]*?)<\/script>/gi)].map(m=>m[1]).filter(Boolean);
 assert.ok(inline.length>0); for(const script of inline)new vm.Script(script);
 new vm.Script(hosted);
});
