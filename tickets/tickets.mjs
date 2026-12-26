import { readFileSync, writeFileSync, existsSync } from 'node:fs';
import { createHash } from 'node:crypto';
import { resolve, basename } from 'node:path';
import { pathToFileURL } from 'node:url';

const hash = value => createHash('sha256').update(JSON.stringify(value)).digest('hex');
const clean = (value, limit) => {
  if (typeof value !== 'string' || !value.trim() || value.length > limit)
    throw new Error('Missing or oversized text field');
  return value.trim();
};
const required = (value, pattern, label) => {
  if (typeof value !== 'string' || !pattern.test(value)) throw new Error('Invalid ' + label);
  return value;
};
const fileName = value => typeof value === 'string' ? value.split(/[\\/]/).pop() : '';
const redact = value => String(value ?? '').replace(/(?:[A-Za-z]:[\\/](?:[^\s|"'<>]+[\\/])+|(?:\/home\/|\/Users\/)[^\s|"'<>]+\/)/g, '[local path]/')
  .replace(/(authorization\s*[:=]\s*(?:bearer\s+)?|(?:password|api[_ -]?key|token|secret)\s*[:=]\s*)[^\s,;|]+/gi,'$1[redacted]')
  .replace(/\b(?:gh[pousr]_[A-Za-z0-9_]+|github_pat_[A-Za-z0-9_]+|sk-[A-Za-z0-9_-]+)\b/g,'[redacted]')
  .slice(0,2600);
export function draftFromReport(report, incidentIndex) {
  if (report?.done !== true || !Array.isArray(report.rows)) throw new Error('A completed test report is required');
  if (!Number.isInteger(incidentIndex)) throw new Error('Incident index must be an integer');
  const row = report.rows.find(x => x.index === incidentIndex);
  if (!row || row.status !== 'fail') throw new Error('Only a confirmed failed check creates a defect draft');
  const name=redact(row.name || row.check || 'Selected check').slice(0,180);
  const location=fileName(row.source) + (Number.isInteger(row.line) ? ':'+row.line : '');
  const body = ['TestThisPuppy confirmed a failed check.', '', 'Check: '+name,
    'Reported location: '+(location || 'Not reported'),
    'Observed evidence (review for confidential data):', redact(row.detail || 'No detail reported'),
    '', 'Reproduction: rerun the same reviewed local test profile and selected check.',
    'Expected result: the selected check passes its existing assertions.',
    'Note: reported location may be the test assertion, not the implementation root cause.'].join('\n');
  return {version:1, reportId:String(report.id || '').slice(0,100), incidentIndex, title:'Test failure: '+name, description:body};
}
const slug=/^[A-Za-z0-9][A-Za-z0-9_.-]{0,99}$/;
const encoded = value => encodeURIComponent(value);
const html = value => value.replace(/[&<>"']/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[c]));
function adf(text) {
  return {type:'doc',version:1,content:text.split('\n').map(line=>({type:'paragraph',content:line?[{type:'text',text:line}]:[]}))};
}
export function buildPreview(draft, destination) {
  if(draft?.version!==1||!Number.isInteger(draft.incidentIndex)) throw new Error('Invalid ticket draft');
  const title=clean(draft.title,240), description=clean(draft.description,8000);
  let request, target, provider=destination?.provider;
  if(provider==='github'){
    const owner=required(destination.owner,slug,'GitHub owner'), repo=required(destination.repo,slug,'GitHub repository');
    target={provider,owner,repo};
    request={url:'https://api.github.com/repos/'+encoded(owner)+'/'+encoded(repo)+'/issues',contentType:'application/json',payload:{title,body:description}};
  } else if(provider==='jira'){
    const site=required(destination.site,/^[a-z0-9][a-z0-9-]{0,62}\.atlassian\.net$/i,'Jira Cloud hostname').toLowerCase();
    const project=required(destination.project,/^[A-Z][A-Z0-9_]{0,39}$/,'Jira project key');
    const issueType=clean(destination.issueType||'Bug',70);
    target={provider,site,project,issueType};
    request={url:'https://'+site+'/rest/api/3/issue',contentType:'application/json',payload:{fields:{project:{key:project},issuetype:{name:issueType},summary:title,description:adf(description)}}};
  } else if(provider==='azure'){
    const organization=required(destination.organization,slug,'Azure organization');
    const project=clean(destination.project,128), workItemType=clean(destination.workItemType||'Bug',70);
    if(/[\/\\?#]/.test(project+workItemType))throw new Error('Invalid Azure project or work item type');
    target={provider,organization,project,workItemType};
    request={url:'https://dev.azure.com/'+encoded(organization)+'/'+encoded(project)+'/_apis/wit/workitems/$'+encoded(workItemType)+'?api-version=7.1',
      contentType:'application/json-patch+json',payload:[{op:'add',path:'/fields/System.Title',value:title},{op:'add',path:'/fields/System.Description',value:'<p>'+html(description).replace(/\n/g,'<br>')+'</p>'}]};
  }else throw new Error('Choose github, jira or azure');
  const content={version:1, draft:{version:1,reportId:String(draft.reportId||'').slice(0,100),incidentIndex:draft.incidentIndex,title,description},target,request};
  return {...content,approvalSha256:hash(content)};
}
export function validateApproval(preview, approvedSha256){
  const rebuilt=buildPreview(preview.draft,preview.target);
  if(JSON.stringify(rebuilt)!==JSON.stringify(preview)||approvedSha256!==rebuilt.approvalSha256)
    throw new Error('Approval does not match exact destination and content; review another preview');
  return rebuilt;
}
function credential(env,name) {
  const value=env[name]; if(typeof value!=='string'||!value.trim()||/[\r\n]/.test(value)) throw new Error('Missing local environment credential '+name);
  return value;
}
function headersFor(p,env){
  const h={'Content-Type':p.request.contentType,Accept:'application/json','User-Agent':'TestThisPuppy-ticket-integration'};
  if(p.target.provider==='github'){
    h.Authorization='Bearer '+credential(env,'TTP_GITHUB_TOKEN');h.Accept='application/vnd.github+json';h['X-GitHub-Api-Version']='2026-03-10';
  }else if(p.target.provider==='jira'){
    h.Authorization='Basic '+Buffer.from(credential(env,'TTP_JIRA_EMAIL')+':'+credential(env,'TTP_JIRA_TOKEN')).toString('base64');
  }else h.Authorization='Basic '+Buffer.from(':'+credential(env,'TTP_AZURE_PAT')).toString('base64');
  return h;
}
export async function submitApproved(preview,approvedSha256,{env=process.env,transport=fetch}={}){
  const p=validateApproval(preview,approvedSha256);
  const headers=headersFor(p,env);
  const response=await transport(p.request.url,{method:'POST',headers,body:JSON.stringify(p.request.payload),redirect:'error',signal:AbortSignal.timeout(20000)});
  if(!response.ok)throw new Error('Tracker returned HTTP '+response.status+'; no success confirmed');
  let data;try{data=await response.json();}catch{throw new Error('Tracker returned unreadable response; check for a created issue before retrying');}
  const t=p.target; let id,url;
  if(t.provider==='github'){
    id=String(data.number||'');required(id,/^[1-9]\d*$/,'created issue number');url='https://github.com/'+encoded(t.owner)+'/'+encoded(t.repo)+'/issues/'+id;
  }else if(t.provider==='jira'){
    id=required(data.key,/^[A-Z][A-Z0-9_]*-[1-9]\d*$/,'created Jira issue key');url='https://'+t.site+'/browse/'+id;
  }else{
    id=String(data.id||'');required(id,/^[1-9]\d*$/,'created work item ID');url='https://dev.azure.com/'+encoded(t.organization)+'/'+encoded(t.project)+'/_workitems/edit/'+id;
  }
  return {version:1,status:'created',provider:t.provider,id,url,approvalSha256:p.approvalSha256};
}
export async function fetchTicket(destination,id,{env=process.env,transport=fetch}={}){
  const p=buildPreview({version:1,incidentIndex:0,title:'Read ticket',description:'Read only'},destination);
  const t=p.target;
  let url;
  if(t.provider==='jira') url='https://'+t.site+'/rest/api/3/issue/'+encoded(required(id,/^[A-Z][A-Z0-9_]*-[1-9]\d*$/,'Jira issue ID'));
  else if(t.provider==='github') url=p.request.url+'/'+required(id,/^[1-9]\d*$/,'GitHub issue number');
  else url='https://dev.azure.com/'+encoded(t.organization)+'/'+encoded(t.project)+'/_apis/wit/workitems/'+required(id,/^[1-9]\d*$/,'Azure work item ID')+'?api-version=7.1';
  const response=await transport(url,{method:'GET',headers:headersFor(p,env),redirect:'error',signal:AbortSignal.timeout(20000)});
  if(!response.ok)throw new Error('Tracker read failed HTTP '+response.status);
  return response.json();
}
const read = path=>JSON.parse(readFileSync(path,'utf8').replace(/^\uFEFF/,''));
const writeNew=(path,value)=>writeFileSync(path,JSON.stringify(value,null,2)+'\n',{flag:'wx'});
async function main(args){
  const [mode,a,b,c]=args;
  if(mode==='preview-bundle' && args.length===3){const bundle=read(a);writeNew(b,buildPreview(bundle.draft,bundle.destination));return;}
  if(args.length!==4||!['draft','preview','submit-approved'].includes(mode))
    throw new Error('Usage: tickets.mjs draft REPORT INDEX NEW-DRAFT | preview DRAFT DESTINATION NEW-PREVIEW | submit-approved PREVIEW APPROVED-SHA NEW-RECEIPT');
  if(mode==='draft'){
    if(!/^\d+$/.test(b))throw new Error('Invalid incident index');
    writeNew(c,draftFromReport(read(a),Number(b)));return;
  }
  if(mode==='preview'){writeNew(c,buildPreview(read(a),read(b)));return;}
  const p=read(a);
  validateApproval(p,b); headersFor(p,process.env);
  if(existsSync(c))throw new Error('Receipt already exists');
  // Reserve the receipt before network activity, and never auto-retry a possibly-created issue.
  const marker=resolve(a)+'.submission.json';
  writeNew(marker,{status:'attempted',approvalSha256:b});
  writeNew(c,{status:'attempted',approvalSha256:b});
  try{const result=await submitApproved(p,b);writeFileSync(c,JSON.stringify(result,null,2)+'\n');console.log('Created '+result.url);}
  catch(error){const result={status:'unconfirmed',approvalSha256:b,message:String(error.message).slice(0,200)};writeFileSync(c,JSON.stringify(result,null,2)+'\n');throw new Error('Submission not confirmed; inspect tracker before another attempt. '+result.message);}
}
if(process.argv[1] && import.meta.url===pathToFileURL(resolve(process.argv[1])).href)
  main(process.argv.slice(2)).catch(e=>{console.error(e.message);process.exitCode=1;});
