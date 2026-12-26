import test from 'node:test';
import assert from 'node:assert/strict';
import {intakeTicket,buildReproductionPlan,analyzeReproduction} from './triage.mjs';
import {fetchTicket} from './tickets.mjs';
const items=[['github',{number:7,title:'Checkout ignores quantity',body:'Expected total 1083.'}],['jira',{key:'CART-7',fields:{summary:'Checkout ignores quantity',description:{type:'doc',content:[{type:'paragraph',content:[{type:'text',text:'Expected total 1083.'}]}]}}}],['azure',{id:7,fields:{'System.Title':'Checkout ignores quantity','System.Description':'<p>Expected total 1083.</p>'}}]];
const intake=intakeTicket(...items[0]);
const hash='b'.repeat(64), request={kind:'snippet',language:'javascript',code:'const x=;',checks:['code'],trust:false};
const plan=buildReproductionPlan(intake,request,{expectedFailure:'1083'},hash);
const actual={done:true,requestSha256:hash,id:'test-result',behaviorTestsExecuted:true,exitCode:1,rows:[{status:'fail',name:'Cart',detail:'Expected 1083; observed 541',source:'cart.test.cjs',line:8,locationKind:'test-assertion'},{status:'pass',name:'Syntax'}]};
test('import Jira ADF, GitHub and Azure descriptions as text only',()=>{for(const [provider,item] of items){const i=intakeTicket(provider,item);assert.equal(i.status,'unverified');assert.match(i.description,/1083/);assert.match(i.notice,/untrusted/);}});
test('reproduction requires selected local checks and reviewed signature',()=>{assert.equal(plan.requestSha256,hash);assert.throws(()=>buildReproductionPlan(intake,{...request,kind:'project',target:'https://example.com'}, {expectedFailure:'1083'},hash));assert.throws(()=>buildReproductionPlan(intake,request,{expectedFailure:''},hash));});
test('matching, different, source-only, skipped and non-reproduced outcomes differ',()=>{
 const a=analyzeReproduction(plan,actual);assert.equal(a.outcome,'matching-failure-reproduced');assert.equal(a.findings[0].line,8);
 assert.equal(analyzeReproduction(plan,{...actual,behaviorTestsExecuted:false}).outcome,'matching-source-failure-observed');
 assert.equal(analyzeReproduction(plan,{...actual,rows:[{status:'fail',detail:'unrelated'}]}).outcome,'different-failure-observed');
 assert.equal(analyzeReproduction(plan,{...actual,rows:[{status:'skip'}],exitCode:3}).outcome,'incomplete');
 assert.equal(analyzeReproduction(plan,{...actual,rows:[{status:'pass'}],exitCode:0}).outcome,'not-reproduced-in-selected-checks');
 assert.throws(()=>analyzeReproduction(plan,{...actual,requestSha256:'bad'}));
});
test('fetch read adapters make GET only with known endpoints; no external calls',async()=>{
 const targets=[{provider:'github',owner:'demo',repo:'cart'},{provider:'jira',site:'demo.atlassian.net',project:'CART'},{provider:'azure',organization:'demo',project:'Cart'}];
 const env={TTP_GITHUB_TOKEN:'mock',TTP_JIRA_EMAIL:'mock@example.test',TTP_JIRA_TOKEN:'mock',TTP_AZURE_PAT:'mock'};
 for(let i=0;i<targets.length;i++){
  const t=targets[i],id=i===1?'CART-7':'7';
  const result=await fetchTicket(t,id,{env,transport:async(url,opts)=>{assert.equal(opts.method,'GET');assert.equal(opts.redirect,'error');assert.ok(url.includes(id));assert.ok(!opts.body);return new Response(JSON.stringify(items[i][1]),{status:200});}});
  assert.equal(intakeTicket(t.provider,result).status,'unverified');
 }
});
