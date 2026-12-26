"use strict";
const $ = (id) => document.getElementById(id);
const encoder = new TextEncoder(), decoder = new TextDecoder();
let adminToken = "", cryptoKey = null, timer = null, selectedJob = "", lastReport = null, refreshing = false;

function bytesToB64(bytes) { let binary = ""; for (const b of bytes) binary += String.fromCharCode(b); return btoa(binary); }
function b64ToBytes(value) { return Uint8Array.from(atob(value), ch => ch.charCodeAt(0)); }
async function importJobKey(value) {
  const raw = b64ToBytes(value.trim());
  if (raw.length !== 32) throw new Error("The shared job key must decode to 32 bytes.");
  return crypto.subtle.importKey("raw", raw, {name:"AES-GCM"}, false, ["encrypt", "decrypt"]);
}
async function encryptObject(value) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const encrypted = await crypto.subtle.encrypt({name:"AES-GCM",iv}, cryptoKey, encoder.encode(JSON.stringify(value)));
  return {iv:bytesToB64(iv),data:bytesToB64(new Uint8Array(encrypted))};
}
async function decryptObject(envelope) {
  if (!envelope || !envelope.iv || !envelope.data) return null;
  const decrypted = await crypto.subtle.decrypt({name:"AES-GCM",iv:b64ToBytes(envelope.iv)}, cryptoKey, b64ToBytes(envelope.data));
  return JSON.parse(decoder.decode(decrypted));
}
async function api(path, options = {}) {
  const response = await fetch(path, {cache:"no-store", ...options, headers:{"Authorization":"Bearer " + adminToken, "Content-Type":"application/json", ...(options.headers || {})}});
  if (response.status === 204) return null;
  const body = await response.json().catch(() => ({}));
  if (!response.ok) throw new Error(body.error || ("HTTP " + response.status));
  return body;
}
function showKind() {
  const kind = $("kind").value;
  $("snippet-fields").classList.toggle("hidden",kind !== "snippet");
  $("project-fields").classList.toggle("hidden",kind !== "project");
  $("repository-fields").classList.toggle("hidden",kind !== "repository");
  $("site-fields").classList.toggle("hidden",kind !== "site");
}
function setRunnerStatus(online, seenAt) {
  const node = $("runner-status");
  node.textContent = online ? "Runner online" : "Runner offline";
  node.className = "status " + (online ? "online" : "offline");
  if (seenAt) node.title = "Last seen " + seenAt;
}
function labelFor(request) {
  const kind = request?.kind || "check";
  if (kind === "snippet") return "Pasted " + (request.language || "code");
  if (kind === "project") return "Project folder: " + (request.target || "");
  if (kind === "repository") return "Repository: " + (request.target || "");
  if (kind === "site") return "Website: " + (request.target || "");
  return "TestThisPuppy check";
}
function stateClass(state) {
  if (state === "complete") return "status online";
  if (state === "failed" || state === "interrupted") return "status offline";
  return "status queued";
}
function appendText(parent, tag, text, className) {
  const el = document.createElement(tag); el.textContent = text ?? ""; if (className) el.className = className; parent.appendChild(el); return el;
}
async function connect() {
  $("connect-error").textContent = "";
  try {
    if (!window.isSecureContext) throw new Error("Open this dashboard over HTTPS, or use localhost for development.");
    const key = await importJobKey($("job-key").value);
    const token = $("admin-token").value.trim();
    if (token.length < 32) throw new Error("Enter the dashboard access token.");
    adminToken = token; cryptoKey = key;
    await api("/api/jobs");
    sessionStorage.setItem("tpp-admin", adminToken);
    sessionStorage.setItem("tpp-job-key", $("job-key").value.trim());
    $("workspace").classList.remove("hidden"); $("disconnect").classList.remove("hidden"); $("connect").textContent = "Connected";
    await refreshAll(); clearInterval(timer); timer = setInterval(refreshAll, 2200);
  } catch (e) {
    adminToken = ""; cryptoKey = null; $("connect-error").textContent = e.message;
  }
}
function disconnect() {
  clearInterval(timer); timer = null; adminToken = ""; cryptoKey = null; selectedJob = ""; lastReport = null;
  sessionStorage.removeItem("tpp-admin"); sessionStorage.removeItem("tpp-job-key");
  $("workspace").classList.add("hidden"); $("disconnect").classList.add("hidden"); $("connect").textContent = "Connect";
  $("admin-token").value = ""; $("job-key").value = "";
}
async function submitJob() {
  $("run-error").textContent = "";
  const kind = $("kind").value, request = {kind,level:$("level").value};
  if (kind === "snippet") { request.language = $("language").value; request.code = $("code").value; if (!request.code.trim()) throw new Error("Paste some code first."); }
  if (kind === "project") { request.target = $("project").value.trim(); request.noTests = $("no-tests").checked; request.noMutation = $("no-mutation").checked; if (!request.target) throw new Error("Enter a project folder path on the runner computer."); }
  if (kind === "repository") { request.target = $("repository").value.trim(); request.trust = $("trust").checked; if (!request.target) throw new Error("Enter a Git repository address."); }
  if (kind === "site") { request.target = $("site").value.trim(); if (!request.target) throw new Error("Enter a website address."); }
  if (encoder.encode(JSON.stringify(request)).length > 2_500_000) throw new Error("This job is too large for the hosted relay. Use the local dashboard for large code inputs.");
  const button = $("run"); button.disabled = true;
  try {
    const payload = await encryptObject(request);
    const created = await api("/api/jobs",{method:"POST",body:JSON.stringify({payload})});
    selectedJob = created.id; await refreshAll();
  } finally { button.disabled = false; }
}
async function refreshAll() {
  if (!adminToken || refreshing) return;
  refreshing = true;
  try {
    const [jobs,status] = await Promise.all([api("/api/jobs"),api("/api/status")]);
    setRunnerStatus(status.runnerOnline,status.runnerSeenAt);
    renderJobs(jobs);
    if (selectedJob) await renderDetail(selectedJob);
  } catch (e) {
    $("connect-error").textContent = e.message;
    if (/authentication/i.test(e.message)) disconnect();
  } finally { refreshing = false; }
}
function renderJobs(jobs) {
  const box = $("jobs"); box.replaceChildren();
  if (!jobs.length) { appendText(box,"p","No checks yet.","hint"); return; }
  for (const job of jobs) {
    const button = document.createElement("button"); button.type = "button"; button.className = "job" + (job.id === selectedJob ? " selected" : "");
    const title = appendText(button,"strong",job.state === "queued" ? "Waiting for runner" : job.state === "running" ? "Running" : job.state === "complete" ? "Complete" : job.state === "interrupted" ? "Interrupted" : "Failed");
    title.className = stateClass(job.state).replace("status ","");
    appendText(button,"small",new Date(job.createdAt).toLocaleString() + " · " + job.id);
    button.addEventListener("click",()=>{selectedJob=job.id;refreshAll();}); box.appendChild(button);
  }
}
async function renderDetail(id) {
  const job = await api("/api/jobs/" + encodeURIComponent(id));
  $("detail-empty").classList.add("hidden"); $("detail").classList.remove("hidden");
  $("detail-state").textContent = job.state; $("detail-state").className = stateClass(job.state);
  $("detail-time").textContent = "Created " + new Date(job.createdAt).toLocaleString();
  $("detail-error").textContent = job.error || "";
  try {
    const request = await decryptObject(job.request);
    $("detail-title").textContent = labelFor(request);
  } catch (e) {
    $("detail-title").textContent = "Encrypted job";
    $("detail-error").textContent = "Could not decrypt job data. Check that the shared job key matches the local runner.";
  }
  let log = "";
  try { const progress = await decryptObject(job.progress); if (progress?.log) log = progress.log; } catch (e) { $("detail-error").textContent = "Could not decrypt progress. Check the shared job key."; }
  try {
    const result = await decryptObject(job.result);
    if (result) {
      log = result.log || log;
      renderReport(result);
    }
  } catch (e) { $("detail-error").textContent = "Could not decrypt result. Check the shared job key."; }
  $("log").textContent = log || (job.state === "queued" ? "Waiting for the local runner…" : job.state === "interrupted" ? "The service restarted while this check was running." : "Waiting for runner output…");
}
function displayStatus(item) {
  // Legacy result.kind is authoritative for old reports; skip can be passed=true.
  if (item.status === "fail") return "FAIL";
  if (item.status === "skip" || item.kind === "skip") return "SKIP";
  if (item.status === "review" || item.kind === "review") return "REVIEW";
  if (item.passed === false) return "FAIL";
  const verification = item.executionEvidence?.verificationStatus;
  if (["INCOMPLETE", "UNVERIFIED", "UNKNOWN", "REVIEW", "BLOCKED"].includes(verification)) return verification;
  if (item.kind === "unit" && !item.executionEvidence) return "UNVERIFIED";
  return item.status === "pass" || item.passed === true ? "PASS" : "UNVERIFIED";
}
function renderReport(result) {
  const box = $("results"), list = $("result-list"); box.classList.remove("hidden"); list.replaceChildren();
  const report = result.report;
  if (report && Array.isArray(report.results)) {
    for (const item of report.results) {
      const status = displayStatus(item);
      const row = document.createElement("div"); row.className = "result-row" + (status === "FAIL" ? " failed" : "");
      appendText(row,"strong",status + ": " + (item.name || item.kind || "check"));
      appendText(row,"div",item.detail || "", "detail"); list.appendChild(row);
    }
    lastReport = report;
  } else {
    appendText(list,"p",result.reportMessage || result.error || "No JSON report was produced.","hint"); lastReport = report || null;
  }
  $("exit-code").textContent = "Verification exit code: " + result.exitCode +
    (Number.isInteger(result.processExitCode) && result.processExitCode !== result.exitCode ?
      " | Process exit code: " + result.processExitCode : "");
}

$("kind").addEventListener("change",showKind);
$("connect").addEventListener("click",connect);
$("disconnect").addEventListener("click",disconnect);
$("refresh").addEventListener("click",refreshAll);
$("run").addEventListener("click",()=>submitJob().catch(e=>$("run-error").textContent=e.message));
$("download-report").addEventListener("click",()=>{
  if (!lastReport) return;
  const url = URL.createObjectURL(new Blob([JSON.stringify(lastReport,null,2)],{type:"application/json"}));
  const a = document.createElement("a"); a.href=url; a.download="testthispuppy-report.json"; a.click(); URL.revokeObjectURL(url);
});
const savedToken = sessionStorage.getItem("tpp-admin"), savedKey = sessionStorage.getItem("tpp-job-key");
if (savedToken && savedKey) { $("admin-token").value=savedToken; $("job-key").value=savedKey; connect(); }
