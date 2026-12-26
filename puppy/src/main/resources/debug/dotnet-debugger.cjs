"use strict";
// NetCoreDbg DAP controller for one reviewed prebuilt Debug .NET project. Never evaluates expressions.
const fs=require("node:fs"), path=require("node:path"), crypto=require("node:crypto");
const {spawn}=require("node:child_process"), {createInterface}=require("node:readline");
const [rootArg,sourceArg,lineArg,mode]=process.argv.slice(2);
let root,source,line=Number(lineArg),child,seq=0,buffer=Buffer.alloc(0),threadId,exited,hit=false,actionPending=false,stopping=false;
const pending=new Map(), listeners=new Map();
const state={status:"starting",source:sourceArg||"",line,column:0,variables:[],output:"",message:"Connecting to pinned NetCoreDbg"};
const terminal=()=>["stopped","finished","error"].includes(state.status);
function emit(status,message){if(status)state.status=status;if(message)state.message=message;process.stdout.write(JSON.stringify(state)+"\n");}
function output(text){if(terminal())return;state.output=(state.output+String(text)).slice(-32000);emit();}
function within(base,file){const rel=path.relative(base,file);return rel!==""&&!path.isAbsolute(rel)&&rel!==".."&&!rel.startsWith(".."+path.sep);}
function regularIn(base,file){try{const resolved=fs.realpathSync(file);return within(base,resolved)&&fs.statSync(resolved).isFile()?resolved:null;}catch{return null;}}
function chooseProject(){
 let folder=path.dirname(source);
 while(folder===root||within(root,folder)){
  const projects=fs.readdirSync(folder,{withFileTypes:true}).filter(e=>e.isFile()&&e.name.endsWith(".csproj"));
  if(projects.length>1)throw new Error("Multiple project files beside source; choose an unambiguous local project.");
  if(projects.length===1)return folder;
  if(folder===root)break;folder=path.dirname(folder);
 }
 throw new Error("No .csproj for selected source inside the trusted root.");
}
function chooseAssembly(project){
 const debug=path.join(project,"bin","Debug");
 if(!fs.existsSync(debug))throw new Error("Build the reviewed project in Debug with portable PDB before debugging.");
 const candidates=[];
 // Typical framework and framework/RID output directories only. Never search deployment trees.
 for(const tfm of fs.readdirSync(debug,{withFileTypes:true}).filter(x=>x.isDirectory())){
  const folder=path.join(debug,tfm.name);
  const levels=[folder,...fs.readdirSync(folder,{withFileTypes:true}).filter(x=>x.isDirectory()&&/^(win|linux|osx)-/.test(x.name)).map(x=>path.join(folder,x.name))];
  for(const dir of levels){
   for(const file of fs.readdirSync(dir,{withFileTypes:true}).filter(x=>x.isFile()&&x.name.endsWith(".runtimeconfig.json"))){
    const stem=file.name.slice(0,-".runtimeconfig.json".length);
    const config=regularIn(project,path.join(dir,file.name));
    const dll=regularIn(project,path.join(dir,stem+".dll"));
    const pdb=regularIn(project,path.join(dir,stem+".pdb"));
    if(config&&dll&&pdb)candidates.push({config,dll,pdb});
   }
  }
 }
 if(candidates.length!==1)throw new Error("Expected exactly one prebuilt runnable Debug DLL with matching runtimeconfig and portable PDB. Rebuild/select an unambiguous project; multiple frameworks or outputs need an explicit adapter target.");
 const target=candidates[0];
 if(fs.statSync(source).mtimeMs>fs.statSync(target.dll).mtimeMs||fs.statSync(source).mtimeMs>fs.statSync(target.pdb).mtimeMs)
  throw new Error("Source is newer than Debug binaries. Rebuild the reviewed project first.");
 // Portable PDB begins with BSJB metadata signature.
 const fd=fs.openSync(target.pdb,"r");try{const magic=Buffer.alloc(4);fs.readSync(fd,magic,0,4,0);if(magic.toString()!=="BSJB")throw new Error("A portable PDB is required.");}finally{fs.closeSync(fd);}
 return target.dll;
}
function debuggerPath(){
 if(process.platform!=="win32"||process.arch!=="x64"||!process.env.LOCALAPPDATA)throw new Error("Pinned NetCoreDbg adapter is currently installed and verified on Windows x64 only.");
 const cache=path.join(process.env.LOCALAPPDATA,"TestThisPuppy","tools","netcoredbg","3.2.0-1092-win64");
 const exe=regularIn(cache,path.join(cache,"bin","netcoredbg","netcoredbg.exe"));
 if(!exe)throw new Error("Approved pinned Samsung NetCoreDbg 3.2.0-1092 cache required. No automatic download.");
 const actual=crypto.createHash("sha256").update(fs.readFileSync(exe)).digest("hex");
 if(actual!=="23fc802866a03c5aa02484937d61ecbccf0ca731718d1840b0871f153340a823")throw new Error("NetCoreDbg executable hash differs from approved release.");
 return exe;
}
function send(command,args={}){
 return new Promise((resolve,reject)=>{
  const id=++seq;
  const timer=setTimeout(()=>{pending.delete(id);reject(new Error(command+" timed out"));},20000);
  pending.set(id,{resolve,reject,timer});
  const body=Buffer.from(JSON.stringify({seq:id,type:"request",command,arguments:args}));
  child.stdin.write(Buffer.concat([Buffer.from("Content-Length: "+body.length+"\r\n\r\n"),body]));
 });
}
function waitEvent(event){
 return new Promise((resolve,reject)=>{
  const timer=setTimeout(()=>{listeners.delete(event);reject(new Error(event+" timed out"));},20000);
  listeners.set(event,{resolve:(v)=>{clearTimeout(timer);resolve(v);}});
 });
}
function finish(status,message){
 if(!terminal()){state.variables=[];emit(status,message);}
 clearTimeout(timeout);
 if(child&&!child.killed){
  send("disconnect",{terminateDebuggee:true}).catch(()=>{}).finally(()=>child.kill());
  setTimeout(()=>child.kill(),1200).unref();
 }
 setTimeout(()=>process.exit(status==="error"?1:0),1700).unref();
}
function fail(error){finish("error",String(error.message||error));}
async function pause(body){
 if(terminal()||stopping)return;
 threadId=body.threadId;
 if(!Number.isInteger(threadId))throw new Error("DAP pause did not report an actual thread.");
 const frames=(await send("stackTrace",{threadId,startFrame:0,levels:12})).stackFrames||[];
 const frame=frames[0], real=frame?.source?.path&&regularIn(root,frame.source.path);
 if(!real){throw new Error("Debugger stopped outside the reviewed source root; no external source or locals exposed.");}
 const scopes=(await send("scopes",{frameId:frame.id})).scopes||[], values=[];
 for(const scope of scopes){
  if(!["Locals","Arguments"].includes(scope.name)||scope.expensive||!scope.variablesReference)continue;
  const vars=(await send("variables",{variablesReference:scope.variablesReference})).variables||[];
  for(const v of vars){
   // Primitive/string locals only. No evaluate, setVariable, object traversal or getters requested.
   if(v.variablesReference===0&&typeof v.name==="string"&&typeof v.value==="string"&&/^(?:bool|byte|sbyte|char|short|ushort|int|uint|long|ulong|float|double|decimal|string|nint|nuint|System\.(?:Boolean|Byte|SByte|Char|Int16|UInt16|Int32|UInt32|Int64|UInt64|Single|Double|Decimal|String|IntPtr|UIntPtr))$/.test(v.type||""))
    values.push({name:v.name.slice(0,140),value:v.value.slice(0,700)});
   if(values.length>=100)break;
  }
  if(values.length>=100)break;
 }
 if(terminal()||stopping)return;
 hit=true;state.source=real;state.line=frame.line;state.column=frame.column||0;state.variables=values;
 emit("paused","Paused at "+real+":"+frame.line);
}
function received(msg){
 if(msg.type==="response"){
  const waiter=pending.get(msg.request_seq);
  if(waiter){pending.delete(msg.request_seq);clearTimeout(waiter.timer);if(msg.success)waiter.resolve(msg.body||{});else waiter.reject(new Error(msg.message||msg.command+" failed"));}
  return;
 }
 if(msg.type!=="event")return;
 const listener=listeners.get(msg.event);if(listener){listeners.delete(msg.event);listener.resolve(msg.body||{});}
 if(msg.event==="output")output(msg.body?.output||"");
 if(msg.event==="stopped")pause(msg.body||{}).catch(fail);
 if(msg.event==="exited")exited=msg.body?.exitCode;
 if(msg.event==="terminated"&&!terminal())finish("finished","Dotnet exited: "+(Number.isInteger(exited)?exited:"unknown")+(hit?"":"; no breakpoint hit"));
}
function read(chunk){
 buffer=Buffer.concat([buffer,chunk]);
 if(buffer.length>8*1024*1024)return fail(new Error("DAP response exceeds limit"));
 while(true){
  const split=buffer.indexOf("\r\n\r\n");if(split<0)return;
  const match=buffer.subarray(0,split).toString("ascii").match(/(?:^|\r\n)Content-Length:\s*(\d+)\s*(?:\r\n|$)/i);
  if(!match)return fail(new Error("Invalid DAP header"));
  const length=Number(match[1]);if(length>8*1024*1024)return fail(new Error("DAP message exceeds limit"));
  if(buffer.length<split+4+length)return;
  const data=buffer.subarray(split+4,split+4+length);buffer=buffer.subarray(split+4+length);
  try{received(JSON.parse(data.toString("utf8")));}catch(e){fail(e);return;}
 }
}
const timeout=setTimeout(()=>finish("error","Debugger session exceeded five minutes"),300000);
async function start(){
 root=fs.realpathSync(rootArg);source=fs.realpathSync(sourceArg);
 if(!fs.statSync(root).isDirectory()||!regularIn(root,source)||!source.toLowerCase().endsWith(".cs")||!Number.isInteger(line)||line<1||line>1000000||mode!=="script")
  throw new Error("Choose a trusted C# source in the project. This adapter supports prebuilt runnable Debug project mode, not test runners.");
 const exe=debuggerPath(), project=chooseProject(), program=chooseAssembly(project);
 state.source=source;emit("starting","Starting pinned NetCoreDbg: "+path.basename(program));
 const env={...process.env,DOTNET_CLI_TELEMETRY_OPTOUT:"1",DOTNET_NOLOGO:"1"};
 child=spawn(exe,["--interpreter=vscode"],{cwd:project,env,windowsHide:true,stdio:["pipe","pipe","pipe"]});
 child.on("error",fail);child.stdout.on("data",read);child.stderr.on("data",chunk=>output(chunk.toString()));
 child.on("exit",(code)=>{if(!terminal())finish("error","NetCoreDbg disconnected before termination event: "+code);});
 createInterface({input:process.stdin}).on("line",async action=>{
  if(action==="stop"){stopping=true;finish("stopped","Stopped by developer");return;}
  if(state.status!=="paused"||actionPending||!["resume","stepOver","stepInto"].includes(action))return;
  actionPending=true;state.variables=[];emit("running","Running");
  try{await send({resume:"continue",stepOver:"next",stepInto:"stepIn"}[action],{threadId});}catch(e){fail(e);}finally{actionPending=false;}
 }).on("close",()=>{if(!terminal())finish("stopped","Controller disconnected");});
 const initialized=waitEvent("initialized");initialized.catch(fail);
 await send("initialize",{adapterID:"coreclr",clientID:"TestThisPuppy",linesStartAt1:true,columnsStartAt1:true,pathFormat:"path",supportsRunInTerminalRequest:false});
 const launch=send("launch",{program,cwd:project,args:[],stopAtEntry:false,justMyCode:true,console:"internalConsole"});
 // Launch response is allowed to follow configurationDone; preserve errors while configuring.
 launch.catch(fail);await initialized;
 await send("setBreakpoints",{source:{path:source},breakpoints:[{line}]});
 await send("setExceptionBreakpoints",{filters:[]});
 if(state.status==="starting")emit("running","Running to breakpoint");
 await send("configurationDone",{});await launch;
}
start().catch(fail);
