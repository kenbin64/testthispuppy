// Local project tools: inspect data, propose native commands, execute only exact human-approved plans.
import fs from 'node:fs';
import path from 'node:path';
import os from 'node:os';
import crypto from 'node:crypto';
import {spawnSync} from 'node:child_process';
import {pathToFileURL} from 'node:url';

const EXACT=/^\d+\.\d+\.\d+(?:-[0-9A-Za-z.-]+)?(?:\+[0-9A-Za-z.-]+)?$/;
const TOOLS=['eslint','stylelint'];
const PACKAGES=['@angular/core','@angular/cli','@angular/build','@angular-devkit/build-angular','angular','react','react-dom','react-scripts','next','typescript','vitest','@vitest/browser','karma','jasmine-core','jest','@testing-library/react','@playwright/test','cypress',...TOOLS];
const FILES=['package.json','package-lock.json','npm-shrinkwrap.json','yarn.lock','pnpm-lock.yaml','angular.json','tsconfig.json','pom.xml','global.json','pyproject.toml','requirements.txt','pytest.ini','setup.cfg','build.gradle','build.gradle.kts','settings.gradle','settings.gradle.kts','go.mod','Cargo.toml','composer.json','Gemfile','.nvmrc','.node-version','.tool-versions'];
const json=(p)=>JSON.parse(fs.readFileSync(p,'utf8').replace(/^\uFEFF/,''));
const present=(p)=>fs.existsSync(p)&&fs.statSync(p).isFile();
const sha=(x)=>crypto.createHash('sha256').update(x).digest('hex');
const absolute=(p)=>path.resolve(p);
const canonical=(p)=>fs.realpathSync(absolute(p));
const exact=(v)=>typeof v==='string'&&EXACT.test(v)&&!v.includes('..');
const include=(base,p)=>p===base||p.startsWith(base+path.sep);
function safeJSON(p, errors) {
  if(!present(p)) return null;
  try{return json(p);}catch{errors.push('Cannot parse '+p);return null;}
}
function configuredPackage(manifest,n){return manifest?.dependencies?.[n]??manifest?.devDependencies?.[n]??manifest?.optionalDependencies?.[n]??manifest?.peerDependencies?.[n]??null;}
function readPackage(root, name, declared, lock, errors) {
  const f=path.join(root,'node_modules',...name.split('/'),'package.json');
  const installed=safeJSON(f,errors);
  const found=installed?.name===name&&exact(installed?.version)?installed.version:null;
  const lockedRaw=lock?.packages?.['node_modules/'+name]?.version??lock?.dependencies?.[name]?.version;
  const locked=exact(lockedRaw)?lockedRaw:null;
  if(declared===null&&!installed&&!locked)return null;
  return {name,declared,locked,installed:found,metadataFile:found?f:null,
    status: installed&&!found?'invalid-installation':found&&locked&&found!==locked?'lock-mismatch':found?'installed':locked?'locked-not-installed':'declared-not-installed'};
}
function npmLocation(){
  const bin=path.dirname(process.execPath);
  const candidates=[path.join(bin,'node_modules','npm','bin','npm-cli.js'),path.join(bin,'..','lib','node_modules','npm','bin','npm-cli.js'),path.join(bin,'..','share','nodejs','npm','bin','npm-cli.js')];
  if(process.env.APPDATA)candidates.unshift(path.join(process.env.APPDATA,'npm','node_modules','npm','bin','npm-cli.js'));
  for(const cli of candidates){
    if(!present(cli))continue;
    try{const p=json(path.resolve(path.dirname(cli),'..','package.json'));if(p.name==='npm'&&exact(p.version))return {version:p.version,cli:canonical(cli),node:canonical(process.execPath)};}catch{continue;}
  }
  return null;
}
function fingerprints(root, extra){
  const files=[...FILES.map(x=>path.join(root,x)),...extra].sort();
  return Object.fromEntries([...new Set(files)].filter(present).map(p=>[p,sha(fs.readFileSync(p))]));
}
function shellDisplay(program,args){return [program,...args].map(a=>JSON.stringify(a)).join(' ');}
function sign(body){return {...body,approvalSha256:sha(JSON.stringify(body))};}
function verified(plan,approved,action){
  if(plan?.action!==action||typeof approved!=='string')throw new Error('Wrong plan action or missing exact approval hash');
  const {approvalSha256,...body}=plan;
  if(sha(JSON.stringify(body))!==approvalSha256||approved!==approvalSha256)throw new Error('Plan changed or approval does not match');
  return body;
}
function assertFresh(p){for(const [file,digest] of Object.entries(p.fingerprints??{})){if(!present(file)||sha(fs.readFileSync(file))!==digest)throw new Error('Project metadata changed; create and approve a new plan');}}
export function profile(project){
  const root=canonical(project);
  if(!fs.statSync(root).isDirectory())throw new Error('Choose a local project directory');
  const errors=[];
  const manifest=safeJSON(path.join(root,'package.json'),errors);
  const lock=safeJSON(path.join(root,present(path.join(root,'npm-shrinkwrap.json'))?'npm-shrinkwrap.json':'package-lock.json'),errors);
  const angular=safeJSON(path.join(root,'angular.json'),errors);
  const packages=PACKAGES.map(n=>readPackage(root,n,configuredPackage(manifest,n),lock,errors)).filter(Boolean);
  const has=(n)=>packages.some(p=>p.name===n);
  const framework=[...(has('@angular/core')||angular?['Angular']:[]),...(has('angular')?['AngularJS']:[]),...(has('react')||has('react-dom')?['React']:[]),...(has('next')?['Next.js']:[])];
  const metadata={node:{actual:process.version,executable:canonical(process.execPath),declaredRange:manifest?.engines?.node??null},npm:npmLocation(),
    packageManager:manifest?.packageManager??null,lockfile:FILES.filter(f=>['package-lock.json','npm-shrinkwrap.json','yarn.lock','pnpm-lock.yaml'].includes(f)&&present(path.join(root,f))),
    angularTargets:angular?Object.entries(angular.projects??{}).map(([name,p])=>({name,testBuilder:(p.architect??p.targets)?.test?.builder??null})):[],
    scripts:{test:typeof manifest?.scripts?.test==='string'?manifest.scripts.test:null,pretest:manifest?.scripts?.pretest??null,posttest:manifest?.scripts?.posttest??null,lint:manifest?.scripts?.lint??null}};
  const otherManifests=FILES.filter(f=>['pom.xml','global.json','pyproject.toml','requirements.txt','pytest.ini','setup.cfg','build.gradle','build.gradle.kts','settings.gradle','settings.gradle.kts','go.mod','Cargo.toml','composer.json','Gemfile','.nvmrc','.node-version','.tool-versions'].includes(f)&&present(path.join(root,f)));
  const dotnet=fs.readdirSync(root).filter(f=>/\.(slnx?|csproj|fsproj)$/i.test(f));
  return {schema:1,root,framework,metadata,packages,otherManifests,dotnet,errors,
    note:'Root npm metadata only; no package downloads or execution. Installed versions are local manifest evidence, not a guarantee compatible with declared ranges. Other ecosystems use the existing TestThisPuppy native module runner.'};
}
function packageAt(p,n){return p.packages.find(x=>x.name===n);}
function runnable(p,n){const v=packageAt(p,n);return v?.status==='installed';}
function npmGate(p){
  const pm=p.metadata.packageManager;
  if(!p.metadata.npm)throw new Error('No local npm CLI found');
  if(pm&&(!pm.startsWith('npm@')||pm.slice(4).split('+')[0]!==p.metadata.npm.version))throw new Error('Declared package manager differs from available npm; use the project-native runner after configuring that version');
  if(p.metadata.lockfile.some(f=>['pnpm-lock.yaml','yarn.lock'].includes(f))&&!p.metadata.lockfile.some(f=>['package-lock.json','npm-shrinkwrap.json'].includes(f)))throw new Error('Non-npm lockfile detected; no npm execution proposed');
}
export function proposeTest(project){
  const p=profile(project);if(p.errors.length)throw new Error(p.errors.join('; '));
  if(p.packages.some(x=>x.status==='lock-mismatch'||x.status==='invalid-installation'))throw new Error('Installed metadata does not match the lockfile; no test execution proposed');
  let program,args,runner,version,runnerCli=null,reviewedTestFiles=[],notes;
  const script=p.metadata.scripts.test;
  if(script&&script.trim()&&!/^echo\s+["']?Error:\s+no test specified/i.test(script.trim())){
    npmGate(p);
    const configured=[['vitest','vitest'],['jest','jest'],['karma','karma'],['react-scripts','react-scripts'],['ng','@angular/cli']].filter(([word])=>new RegExp('(?:^|\\s|[;&])'+word+'(?:\\s|$)').test(script));
    for(const [,name] of configured)if(!runnable(p,name))throw new Error('Configured runner '+name+' is not installed at the matching local version');
    if(configured.some(([word])=>word==='ng')&&p.metadata.angularTargets.some(x=>x.testBuilder?.includes('karma'))&&!runnable(p,'karma'))throw new Error('Angular Karma builder declared but Karma not installed');
    program=p.metadata.npm.node;args=[p.metadata.npm.cli,'--offline','test'];
    runner=configured.length===1?configured[0][1]:'npm configured test script';version=configured.length===1?packageAt(p,runner).installed:p.metadata.npm.version;
    notes=['Executes the reviewed project npm lifecycle including pretest/posttest where configured. CI and npm offline are hints, not a network sandbox.'];
    // A plain built-in Node test script with no lifecycle hooks needs no intermediary npm shell.
    if(!p.metadata.scripts.pretest&&!p.metadata.scripts.posttest&&/^node --test(?: [A-Za-z0-9_./-]+)*$/.test(script.trim())){
      const files=script.trim().split(' ').slice(2);
      if(files.every(file=>!file.startsWith('-')&&present(path.resolve(p.root,file))&&include(p.root,canonical(path.resolve(p.root,file))))){
        program=canonical(process.execPath);args=['--test','--test-reporter=tap',...files];reviewedTestFiles=files.map(f=>canonical(path.resolve(p.root,f)));runner='node --test';version=process.version;
        notes=['Exact plain Node built-in test invocation; no npm pretest or posttest hooks configured. No network sandbox.'];
      }
    }
  }else if(p.framework.includes('Angular')&&p.metadata.angularTargets.some(t=>t.testBuilder)){
    if(!runnable(p,'@angular/cli'))throw new Error('Angular CLI is not installed locally');
    const targets=p.metadata.angularTargets.filter(t=>t.testBuilder);
    if(targets.length!==1)throw new Error('Multiple Angular test targets; configure an explicit project npm test script');
    if(targets[0].testBuilder.includes('karma')&&!runnable(p,'karma'))throw new Error('Configured Karma is missing locally');
    if((targets[0].testBuilder.endsWith(':unit-test')||targets[0].testBuilder.includes('vitest'))&&!runnable(p,'vitest'))throw new Error('Configured Vitest is missing locally; configure explicit native script if using a different runner');
    const cliPkg=json(packageAt(p,'@angular/cli').metadataFile);const bin=typeof cliPkg.bin==='string'?cliPkg.bin:cliPkg.bin?.ng;
    const dir=path.dirname(packageAt(p,'@angular/cli').metadataFile);
    if(typeof bin!=='string'||!present(path.resolve(dir,bin))||!include(canonical(dir),canonical(path.resolve(dir,bin))))throw new Error('Angular CLI executable not verified');
    runnerCli=canonical(path.resolve(dir,bin));program=canonical(process.execPath);args=[runnerCli,'test',targets[0].name,'--watch=false'];runner='@angular/cli';version=packageAt(p,runner).installed;
    notes=['Invokes the existing Angular workspace test target directly; no new test engine or packages installed.'];
  }else throw new Error('No configured native npm/Angular test runner verified; use the existing TestThisPuppy Node module or configure a test script');
  const body={schema:1,action:'native-test',root:p.root,runner,version,program,args,command:shellDisplay(program,args),environment:{CI:'true',npm_config_offline:'true'},fingerprints:fingerprints(p.root,[...p.packages.map(x=>x.metadataFile).filter(Boolean),...(runnerCli?[runnerCli]:[]),...reviewedTestFiles]),profileFingerprint:sha(JSON.stringify(p)),notes};
  return sign(body);
}
function execute(program,args,{cwd,environment,timeout=300000}={}){
  const env={...process.env,...environment};delete env.NODE_TEST_CONTEXT;const prior=process.env.PATH??'';for(const k of Object.keys(env))if(k.toLowerCase()==='path')delete env[k];env[process.platform==='win32'?'Path':'PATH']=path.dirname(process.execPath)+path.delimiter+prior;const r=spawnSync(program,args,{cwd,env,encoding:'utf8',timeout,windowsHide:true,maxBuffer:2*1024*1024});
  return {exitCode:r.status??null,signal:r.signal??null,stdout:r.stdout??'',stderr:r.stderr??'',error:r.error?.message??null};
}
function outcome(r,plan){
  if(r.error||r.exitCode===null||r.signal)return 'execution-error';
  if(r.exitCode!==0)return 'runner-failed';
  // Only the verified direct built-in Node command owns this native TAP summary.
  // A generic npm script, lifecycle hook or Angular command can print identical text.
  if(plan.runner!=='node --test'||plan.args[0]!=='--test'||plan.args[1]!=='--test-reporter=tap')
    return 'exit-zero-test-count-unverified';
  const plain=r.stdout.replace(/\x1b\[[0-?]*[ -/]*[@-~]/g,'');
  const summaries=[...plain.matchAll(/^# tests (\d+)\r?\n# suites (\d+)\r?\n# pass (\d+)\r?\n# fail (\d+)\r?\n# cancelled (\d+)\r?\n# skipped (\d+)\r?\n# todo (\d+)\r?\n# duration_ms [\d.]+\s*$/gm)];
  if(summaries.length!==1)return 'exit-zero-test-count-unverified';
  const [total,,passed,failed,cancelled,skipped,todo]=summaries[0].slice(1).map(Number);
  if(![total,passed,failed,cancelled,skipped,todo].every(Number.isSafeInteger)||
     passed+failed+cancelled+skipped+todo!==total)return 'exit-zero-test-count-unverified';
  if(total===0)return 'no-tests';
  if(failed>0)return 'runner-failed';
  return passed===total&&cancelled===0&&skipped===0&&todo===0
    ?'runner-reported-pass':'exit-zero-test-count-unverified';
}
export function runApprovedTest(plan,approved){
  const p=verified(plan,approved,'native-test');
  assertFresh(p);
  if(proposeTest(p.root).approvalSha256!==approved)throw new Error('Project profile or tool version changed; re-review the plan');
  const result=execute(p.program,p.args,{cwd:p.root,environment:p.environment});
  return {schema:1,status:outcome(result,p),runner:p.runner,version:p.version,approvalSha256:approved,...result,note:'Runner output is evidence; this command is not a sandbox or a claim all project checks ran. No automatic install.'};
}
function defaultCache(){return path.join(os.homedir(),'.testthispuppy','native-tools');}
function cacheState(cache,tool,version){
  const base=absolute(cache);const prefix=path.join(base,tool,version);const file=path.join(prefix,'node_modules',tool,'package.json');
  if(fs.existsSync(base)&&canonical(base)!==base)throw new Error('Cache root must not resolve through a symbolic link');
  for(const f of [path.join(base,tool),prefix,path.join(prefix,'node_modules'),path.join(prefix,'node_modules',tool)])if(fs.existsSync(f)&&canonical(f)!==f)throw new Error('Cache path resolves through a symbolic link');
  if(present(file)){
    const p=json(file);const lock=path.join(prefix,'package-lock.json');
    if(p.name!==tool||p.version!==version||!present(lock)||json(lock).packages?.['node_modules/'+tool]?.version!==version)throw new Error('Cache package or lock mismatch; do not overwrite it');
    const bin=typeof p.bin==='string'?p.bin:p.bin?.[tool];
    const packageRoot=path.dirname(file);
    const executable=typeof bin==='string'?path.resolve(packageRoot,bin):null;
    if(!executable||!present(executable)||!include(canonical(packageRoot),canonical(executable)))throw new Error('Cached linter executable not verified');
    return {status:'ready',prefix,packageVersion:p.version,bin:canonical(executable)};
  }
  if(fs.existsSync(prefix)&&fs.readdirSync(prefix).length)throw new Error('Incomplete cache directory; do not overwrite it');
  return {status:'missing',prefix};
}
export function proposeLint(project,tool,version,cache=defaultCache()){
  if(!TOOLS.includes(tool)||!exact(version))throw new Error('Select eslint or stylelint and an exact semantic version, not a range, tag or URL');
  const p=profile(project);const base=absolute(cache);
  if(include(p.root,base)||include(base,p.root))throw new Error('Tool cache must be separate from the project');
  const existing=packageAt(p,tool);
  if(existing?.status==='installed'&&existing.installed===version)return {schema:1,action:'reuse-project-tool',tool,version,location:existing.metadataFile,note:'Exact version already installed; no cache install or project change needed.'};
  const state=cacheState(base,tool,version);
  if(state.status==='ready')return {schema:1,action:'reuse-cache',tool,version,...state,note:'Exact pinned version and cache lockfile verified locally. No network/install.'};
  const npm=p.metadata.npm;if(!npm)throw new Error('No local npm CLI available');
  const args=[npm.cli,'install','--prefix',state.prefix,'--ignore-scripts','--no-audit','--no-fund','--save-exact','--package-lock=true','--registry=https://registry.npmjs.org',tool+'@'+version];
  return sign({schema:1,action:'lint-cache-install',root:p.root,cache:base,tool,version,prefix:state.prefix,program:npm.node,args,command:shellDisplay(npm.node,args),npmVersion:npm.version,notes:['Needs explicit approval: downloads the exact package and dependencies into separate local cache; no project modification. Lifecycle scripts disabled. Check tool/package trust and compatibility first. No automatic invocation.']});
}
export function installApprovedLint(plan,approved,{offlineMock}={}){
  const p=verified(plan,approved,'lint-cache-install');
  const fresh=proposeLint(p.root,p.tool,p.version,p.cache);
  if(fresh.action==='reuse-project-tool'||fresh.action==='reuse-cache')return fresh;
  if(fresh.approvalSha256!==approved)throw new Error('Install plan changed; re-review before installation');
  // No external contact during tests: offlineMock is injectable only by module consumers, not CLI flags.
  fs.mkdirSync(p.prefix,{recursive:true});
  const result=offlineMock?offlineMock(p):execute(p.program,p.args,{cwd:p.prefix,environment:{npm_config_ignore_scripts:'true',npm_config_audit:'false',npm_config_fund:'false'}});
  if(result.exitCode!==0||result.error)return {schema:1,status:'installation-failed',...result};
  try{const checked=cacheState(p.cache,p.tool,p.version);if(checked.status!=='ready')throw new Error('Expected exact installed linter and lockfile not present');return {schema:1,...checked,tool:p.tool,version:p.version,installation:offlineMock?'offline-fixture':'npm',approvalSha256:approved};}
  catch(e){return {schema:1,status:'installation-unverified',error:e.message};}
}

function localFile(root, file, role){
  const candidate=canonical(path.resolve(root,file));
  if(!include(root,candidate)||!present(candidate))throw new Error(role+' must be a file inside the reviewed project');
  return candidate;
}
function projectLintBin(meta, tool){
  const p=json(meta);
  const dir=path.dirname(meta);
  const bin=typeof p.bin==='string'?p.bin:p.bin?.[tool];
  if(typeof bin!=='string')throw new Error('Local linter has no verified executable');
  const executable=canonical(path.resolve(dir,bin));
  if(!include(canonical(dir),executable)||!present(executable))throw new Error('Local linter executable not verified');
  return executable;
}
export function proposeLintRun(project,tool,version,source,config,cache=defaultCache()){
  const p=profile(project);
  const src=localFile(p.root,source,'Source');
  const cfg=localFile(p.root,config,'Config');
  if(src===cfg)throw new Error('Source and config must be different files');
  const resolved=proposeLint(p.root,tool,version,cache);
  let bin,metadata,lockFile;
  if(resolved.action==='reuse-project-tool'){
    metadata=resolved.location;bin=projectLintBin(metadata,tool);
    lockFile=path.join(p.root,present(path.join(p.root,'npm-shrinkwrap.json'))?'npm-shrinkwrap.json':'package-lock.json');
  }else if(resolved.action==='reuse-cache'){
    bin=resolved.bin;metadata=path.join(resolved.prefix,'node_modules',tool,'package.json');
    lockFile=path.join(resolved.prefix,'package-lock.json');
  }else throw new Error('Exact linter version is not installed; review the separate lint install proposal first');
  const program=canonical(process.execPath);
  const args=tool==='eslint'?[bin,'--config',cfg,'--format','json',src]:[bin,'--config',cfg,'--formatter','json',src];
  return sign({
    schema:1,action:'native-lint',root:p.root,tool,version,source:src,config:cfg,cache:absolute(cache),
    resolvedFrom:resolved.action,program,args,command:shellDisplay(program,args),
    fingerprints:fingerprints(p.root,[src,cfg,bin,metadata,lockFile]),
    notes:['Runs selected installed linter and explicit config against one reviewed source file without a fix flag.',
      'Configs/plugins can execute code; approval is required. This is not a network or filesystem sandbox.']
  });
}
function lintSummary(p,r){
  if(r.error||r.signal||r.exitCode===null)return {status:'native-lint-error',reason:'Process did not complete'};
  let rows=null;
  for(const out of [r.stdout,r.stderr]) {
    try{const parsed=JSON.parse(out.trim());if(Array.isArray(parsed)){rows=parsed;break;}}catch{/* Native JSON may be in the other stream. */}
  }
  if(!rows)return {status:'native-lint-error',reason:'No valid native JSON result; inspect output'};
  const target=rows.filter(x=>{
    const file=p.tool==='eslint'?x.filePath:x.source;
    if(typeof file!=='string')return false;
    try{return canonical(path.resolve(p.root,file))===p.source;}catch{return false;}
  });
  if(target.length!==1||target[0].ignored)
    return {status:'native-lint-unverified',reason:'Selected file is absent, ignored or repeated in native report'};
  let errors,warnings,diagnostics;
  if(p.tool==='eslint'){
    const row=target[0];
    if(!Number.isInteger(row.errorCount)||!Number.isInteger(row.warningCount)||!Array.isArray(row.messages))
      return {status:'native-lint-unverified',reason:'Missing native lint counts'};
    if(row.messages.some(m=>m.ruleId==null&&/ignored|no matching configuration/i.test(m.message??'')))
      return {status:'native-lint-unverified',reason:'Native result says selected source was ignored/unconfigured'};
    errors=row.errorCount;warnings=row.warningCount;diagnostics=row.messages;
  }else{
    const row=target[0];
    if(!Array.isArray(row.warnings)||row.invalidOptionWarnings?.length)
      return {status:'native-lint-error',reason:'Stylelint output or config is invalid'};
    diagnostics=[...row.warnings,...(row.parseErrors??[])];
    errors=row.warnings.filter(w=>w.severity==='error').length+(row.parseErrors??[]).length;
    warnings=row.warnings.filter(w=>w.severity==='warning').length;
  }
  if(r.exitCode!==0&&errors===0&&warnings===0)
    return {status:'native-lint-error',reason:'Runner failed without reported lint findings',errors,warnings,diagnostics};
  if((p.tool==='eslint'&&![0,1].includes(r.exitCode))||(p.tool==='stylelint'&&![0,2].includes(r.exitCode)))
    return {status:'native-lint-error',reason:'Native runner reported infrastructure/config exit',errors,warnings,diagnostics};
  return {status:errors?'native-lint-findings':warnings?'native-lint-warnings':'native-lint-clean',errors,warnings,diagnostics};
}
export function runApprovedLint(plan,approved){
  const p=verified(plan,approved,'native-lint');
  assertFresh(p);
  const current=proposeLintRun(p.root,p.tool,p.version,p.source,p.config,p.cache);
  if(current.approvalSha256!==approved)throw new Error('Linter selection changed; review new plan');
  const result=execute(p.program,p.args,{cwd:p.root,environment:{CI:'true',npm_config_offline:'true'}});
  return {schema:1,tool:p.tool,version:p.version,source:p.source,config:p.config,resolvedFrom:p.resolvedFrom,
    approvalSha256:approved,...result,...lintSummary(p,result)};
}

const writeNew=(file,data)=>fs.writeFileSync(absolute(file),JSON.stringify(data,null,2)+'\n',{flag:'wx'});
function main([command,...args]){
  const [a,b,c,d,e,f,g]=args;let value,output;
  if(command==='profile'&&args.length===2){value=profile(a);output=b;}
  else if(command==='test-plan'&&args.length===2){value=proposeTest(a);output=b;}
  else if(command==='test-approved'&&args.length===3){if(fs.existsSync(absolute(c)))throw new Error('Choose a fresh receipt path before running');value=runApprovedTest(json(a),b);output=c;}
  else if(command==='lint-plan'&&(args.length===4||args.length===5)){value=proposeLint(a,b,c,e??defaultCache());output=d;}
  else if(command==='lint-run-plan'&&(args.length===6||args.length===7)){value=proposeLintRun(a,b,c,d,e,g??defaultCache());output=f;}
  else if(command==='lint-run-approved'&&args.length===3){if(fs.existsSync(absolute(c)))throw new Error('Choose a fresh lint receipt path');value=runApprovedLint(json(a),b);output=c;}
  else if(command==='lint-install-approved'&&args.length===3){if(fs.existsSync(absolute(c)))throw new Error('Choose a fresh receipt path before installing');value=installApprovedLint(json(a),b);output=c;}
  else throw new Error('Usage: native-tools.mjs profile PROJECT NEW.json | test-plan PROJECT NEW.json | test-approved PLAN APPROVED_SHA NEW.json | lint-plan PROJECT eslint|stylelint EXACT_VERSION NEW.json [CACHE] | lint-install-approved PLAN APPROVED_SHA NEW.json | lint-run-plan PROJECT TOOL EXACT_VERSION SOURCE CONFIG NEW.json [CACHE] | lint-run-approved PLAN APPROVED_SHA NEW.json');
  writeNew(output,value);console.log(JSON.stringify({receipt:absolute(output),status:value.status??value.action??'profile'}));
  if(['runner-failed','execution-error','installation-failed','installation-unverified','native-lint-findings','native-lint-error'].includes(value.status))process.exitCode=1;
  else if(['no-tests','exit-zero-test-count-unverified','native-lint-unverified','native-lint-warnings'].includes(value.status))process.exitCode=3;
}
if(process.argv[1]&&import.meta.url===pathToFileURL(path.resolve(process.argv[1])).href)try{main(process.argv.slice(2));}catch(e){console.error(e.message);process.exitCode=2;}
