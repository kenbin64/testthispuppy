import test from 'node:test';
import assert from 'node:assert/strict';
import {createServer} from 'node:http';
import {once} from 'node:events';
import {draftFromReport,buildPreview,validateApproval,submitApproved} from './tickets.mjs';
const report={done:true,id:'synthetic-cart',rows:[{index:0,status:'fail',name:'Cart total',source:'C:\\Users\\tester\\cart.test.cjs',line:8,detail:'Expected 1083; observed 541; token=secret123'},{index:1,status:'pass',name:'Syntax'},{index:2,status:'review',name:'Style'}]};
const draft=draftFromReport(report,0);
const targets=[{provider:'github',owner:'demo',repo:'cart'},{provider:'jira',site:'demo.atlassian.net',project:'CART',issueType:'Bug'},{provider:'azure',organization:'demo',project:'Cart App',workItemType:'Bug'}];
const env={TTP_GITHUB_TOKEN:'mock-github',TTP_JIRA_EMAIL:'tester@example.test',TTP_JIRA_TOKEN:'mock-jira',TTP_AZURE_PAT:'mock-azure'};
test('draft only confirmed failure, redacts obvious secret and local absolute path',()=>{
 assert.match(draft.description,/1083; observed 541/);
 assert.match(draft.description,/cart.test.cjs:8/);
 assert.doesNotMatch(draft.description,/secret123|Users\\tester/);
 for(const i of [1,2,3])assert.throws(()=>draftFromReport(report,i),/confirmed failed/);
 assert.throws(()=>draftFromReport({...report,done:false},0));
});
test('provider payloads and destination constraints',()=>{
 const [g,j,a]=targets.map(t=>buildPreview(draft,t));
 assert.equal(g.request.url,'https://api.github.com/repos/demo/cart/issues');
 assert.equal(g.request.payload.title,draft.title);
 assert.equal(j.request.payload.fields.project.key,'CART');
 assert.equal(j.request.payload.fields.description.type,'doc');
 assert.deepEqual(j.request.payload.fields.issuetype,{name:'Bug'});
 assert.match(a.request.url,/Cart%20App\/_apis\/wit\/workitems\/\$Bug\?api-version=7.1$/);
 assert.equal(a.request.contentType,'application/json-patch+json');
 assert.equal(a.request.payload[1].path,'/fields/System.Description');
 assert.throws(()=>buildPreview(draft,{provider:'jira',site:'demo.atlassian.net.evil.test',project:'CART'}));
 assert.throws(()=>buildPreview(draft,{provider:'github',owner:'demo/../other',repo:'cart'}));
 assert.throws(()=>buildPreview(draft,{provider:'azure',organization:'demo',project:'../other'}));
});
test('approval pins content, destination and actual payload, rejects edits',()=>{
 const p=buildPreview(draft,targets[0]);
 assert.deepEqual(validateApproval(p,p.approvalSha256),p);
 assert.throws(()=>validateApproval(p,'wrong'));
 const altered=structuredClone(p);altered.request.payload.title='Other';assert.throws(()=>validateApproval(altered,p.approvalSha256));
 assert.throws(()=>validateApproval({...p,target:targets[1]},p.approvalSha256));
});
test('mock HTTP server receives three exact POSTs; confirms issue IDs, no external network',async()=>{
 const seen=[];
 const server=createServer(async(req,res)=>{
  let body='';for await(const chunk of req)body+=chunk;
  seen.push({path:req.url,method:req.method,auth:req.headers.authorization,payload:JSON.parse(body),mime:req.headers['content-type']});
  const id=req.url.endsWith('/github')?{number:23}:req.url.endsWith('/jira')?{key:'CART-24'}:{id:25};
  res.writeHead(201,{'content-type':'application/json'});res.end(JSON.stringify(id));
 });
 server.listen(0,'127.0.0.1');await once(server,'listening');
 try{
  for(const t of targets){
   const p=buildPreview(draft,t);
   const result=await submitApproved(p,p.approvalSha256,{env,transport:(url,options)=>{
    assert.equal(url,p.request.url);return fetch('http://127.0.0.1:'+server.address().port+'/mock/'+t.provider,options);
   }});
   assert.equal(result.status,'created');assert.equal(result.provider,t.provider);
   assert.equal(result.id,{github:'23',jira:'CART-24',azure:'25'}[t.provider]);
   assert.equal(seen.at(-1).method,'POST');assert.deepEqual(seen.at(-1).payload,p.request.payload);
   assert.equal(seen.at(-1).mime,p.request.contentType);
   assert.ok(seen.at(-1).auth);assert.ok(!JSON.stringify(result).includes('mock-'));
  }
  assert.equal(seen.length,3);
 }finally{await new Promise(resolve=>server.close(resolve))}
});
test('invalid approval, missing credentials, rejected response and malformed ID never claim creation',async()=>{
 const p=buildPreview(draft,targets[0]);
 let calls=0;const transport=async()=>{calls++;return new Response('{}',{status:403})};
 await assert.rejects(submitApproved(p,'wrong',{env,transport}),/Approval/);
 await assert.rejects(submitApproved(p,p.approvalSha256,{env:{},transport}),/credential/);
 assert.equal(calls,0);
 await assert.rejects(submitApproved(p,p.approvalSha256,{env,transport}),/HTTP 403/);
 assert.equal(calls,1);
 await assert.rejects(submitApproved(p,p.approvalSha256,{env,transport:async()=>new Response('{"number":"bad"}',{status:201})}),/Invalid created/);
});
