"use strict";
const {spawn} = require("node:child_process");
const {createInterface} = require("node:readline");
const fs = require("node:fs");
const path = require("node:path");
const {pathToFileURL, fileURLToPath} = require("node:url");
const [root, source, lineArg, mode] = process.argv.slice(2);
const line = Number(lineArg);
const state = {status:"starting",source,line,column:0,variables:[],output:"",message:"Connecting to Node Inspector"};
const send = () => process.stdout.write(JSON.stringify(state)+"\n");
const update = (status, message) => { state.status=status; state.message=message; send(); };
const terminal = () => ["finished","stopped","error"].includes(state.status);
const bounded = (s,max=32000) => s.length>max?s.slice(-max):s;
let child, ws, pending = new Map(), seq=0, scripts=new Map(), ready=false, actionPending=false, pauseGen=0;
const timeout = setTimeout(() => stop("Debugger session exceeded five minutes"),300000);
function output(chunk) { state.output=bounded(state.output+chunk.toString()); send(); }
function stop(message="Stopped by developer",status="stopped") {
  if(!terminal()) update(status,message);
  clearTimeout(timeout);
  if(ws) ws.close();
  if(child && !child.killed) child.kill();
  setTimeout(()=>process.exit(status==="error"?1:0),400).unref();
}
function fail(error) { stop(String(error.message||error),"error"); }
function call(method,params={}) {
  return new Promise((resolve,reject)=>{
    const id=++seq;
    const timer=setTimeout(()=>{
      pending.delete(id);
      const error=new Error(method+" timed out");
      error.code="TTP_INSPECTOR_TIMEOUT";
      reject(error);
    },4000);
    pending.set(id,{resolve,reject,timer});
    ws.send(JSON.stringify({id,method,params}));
  });
}
function withinRoot(filename) {
  const rel=path.relative(root,filename);
  return !rel.startsWith(".."+path.sep)&&rel!==".."&&!path.isAbsolute(rel);
}
function userFile(url) {
  try {
    if(!url || !url.startsWith("file:")) return null;
    const absolute=fs.realpathSync(fileURLToPath(url));
    return withinRoot(absolute)?absolute:null;
  } catch { return null; }
}
function primitive(remote) {
  if(!remote) return undefined;
  if(remote.type==="undefined") return "undefined";
  if(remote.subtype==="null") return "null";
  if(remote.type==="string") return JSON.stringify(bounded(remote.value,300));
  if(["number","boolean","bigint"].includes(remote.type)) return remote.unserializableValue??String(remote.value);
  return undefined;
}
async function onPause(params) {
  const gen=++pauseGen;
  const frame=params.callFrames?.[0];
  const filename=frame&&userFile(scripts.get(frame.location.scriptId)||frame.url);
  // Ignore initial runtime break or stepping into Node internals, rather than exposing runtime scope.
  if(!filename || (!params.hitBreakpoints?.length && !ready)) {
    await call("Debugger.resume"); return;
  }
  state.source=filename; state.line=frame.location.lineNumber+1; state.column=frame.location.columnNumber+1;
  state.variables=[]; ready=true;
  const seen=new Set();
  for(const scope of frame.scopeChain||[]) {
    if(!["local","block","closure","catch"].includes(scope.type)||!scope.object.objectId) continue;
    const {result=[]}=await call("Runtime.getProperties",{objectId:scope.object.objectId,ownProperties:true,accessorPropertiesOnly:false,generatePreview:false});
    for(const field of result) {
      if(seen.has(field.name)||field.get||field.set||!field.value) continue;
      seen.add(field.name);
      const value=primitive(field.value);
      if(value!==undefined) state.variables.push({name:field.name,value});
      else if(field.value.type==="object" && field.value.objectId && ["object","array",undefined].includes(field.value.subtype)) {
        // Only shallow, own data properties. Do not evaluate expressions, invoke accessors or inspect proxies.
        const own=await call("Runtime.getProperties",{objectId:field.value.objectId,ownProperties:true,accessorPropertiesOnly:false,generatePreview:false});
        let displayed=0;
        for(const member of own.result||[]) {
          if(member.get||member.set||!member.value) continue;
          const item=primitive(member.value);
          if(item!==undefined) {
            state.variables.push({name:field.name+"."+member.name,value:item});
            displayed++;
          }
          if(displayed>=12||state.variables.length>=100) break;
        }
      }
      if(state.variables.length>=100) break;
    }
    if(state.variables.length>=100) break;
  }
  if(gen===pauseGen&&!terminal()) update("paused","Paused at "+filename+":"+state.line);
}
/** Purpose: Enable Node runtime inspection, with one bounded recovery.
 * Arguments: None.
 * Return: Promise<void>.
 */
async function enableRuntime() {
  try {
    await call("Runtime.enable");
  } catch (error) {
    if (error.code !== "TTP_INSPECTOR_TIMEOUT" || terminal() ||
        child.exitCode !== null || ws.readyState !== WebSocket.OPEN) {
      throw error;
    }
    update("starting", "Runtime inspection timed out; retrying once");
    await call("Runtime.enable");
  }
}
function connect(url) {
  if(!/^ws:\/\/127\.0\.0\.1:\d+\/[\w-]+$/.test(url)) throw new Error("Inspector did not provide a loopback endpoint");
  ws=new WebSocket(url);
  ws.addEventListener("open", async()=>{
    try {
      await enableRuntime(); await call("Debugger.enable");
      await call("Debugger.setBreakpointByUrl",{url:pathToFileURL(source).href,lineNumber:line-1});
      await call("Runtime.runIfWaitingForDebugger");
      if(state.status==="starting") update("running","Running to breakpoint");
    } catch(e){fail(e);}
  });
  ws.addEventListener("message",async ev=>{
    try {
      const msg=JSON.parse(ev.data);
      if(msg.id&&pending.has(msg.id)) {
        const p=pending.get(msg.id); pending.delete(msg.id);clearTimeout(p.timer);
        if(msg.error) p.reject(new Error(msg.error.message)); else p.resolve(msg.result||{});
      } else if(msg.method==="Debugger.scriptParsed") scripts.set(msg.params.scriptId,msg.params.url);
      else if(msg.method==="Debugger.paused") await onPause(msg.params);
      else if(msg.method==="Debugger.resumed"&&!terminal()) {
        ++pauseGen; state.variables=[]; update("running","Running");
      }
    } catch(e){if(!terminal())fail(e);}
  });
  ws.addEventListener("error",()=>{if(!terminal() && child.exitCode===null) fail(new Error("Inspector connection failed"));});
}
try {
  if(!["script","test"].includes(mode)||!Number.isInteger(line)||line<1||!withinRoot(fs.realpathSync(source))) throw new Error("Invalid debug target");
  if(/\.(ts|mts|cts)$/i.test(source) && (mode!=="script" || process.features?.typescript!=="strip")) throw new Error("TypeScript debugger needs Node with actual erasable type stripping enabled; JSX, TSX and transformed source maps are not supported");
  const args=["--inspect-brk=127.0.0.1:0"];
  if(mode==="test") args.push("--test","--test-isolation=none");
  else args.push(source);
  const env={...process.env}; delete env.NODE_OPTIONS; delete env.NODE_PATH;
  child=spawn(process.execPath,args,{cwd:root,env,windowsHide:true,stdio:["ignore","pipe","pipe"]});
  child.on("error",fail);
  child.stdout.on("data",output);
  let stderr="";
  child.stderr.on("data",chunk=>{
    stderr=bounded(stderr+chunk.toString(),4000); output(chunk.toString().replace(/ws:\/\/127\.0\.0\.1:\d+\/[\w-]+/g,"[local inspector]"));
    if(!ws) {
      const match=stderr.match(/Debugger listening on (ws:\/\/[^\s]+)/);
      if(match) {try{connect(match[1]);}catch(e){fail(e);}}
    }
    if(stderr.includes("Waiting for the debugger to disconnect")) ws?.close();
  });
  child.on("exit",(code,signal)=>{
    clearTimeout(timeout);
    if(!terminal()) update("finished","Node exited: "+(signal||code));
    ws?.close(); process.exit(0);
  });
  createInterface({input:process.stdin}).on("line",async action=>{
    if(action==="stop") return stop();
    if(state.status!=="paused"||actionPending) return;
    if(!["resume","stepOver","stepInto"].includes(action)) return;
    actionPending=true;
    try {await call("Debugger."+action);}catch(e){fail(e);}finally{actionPending=false;}
  }).on("close",()=>stop("Controller disconnected"));
  send();
} catch(e){fail(e);}

