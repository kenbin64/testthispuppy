'use strict';
const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');

const SOURCE_CHECKS = Object.freeze(['code', 'quality']);
const PROJECT_CHECKS = Object.freeze(['code', 'quality', 'unit', 'module']);
const EXIT_OUTCOMES = new Map([[0, 'passed_selected_checks'], [1, 'failed'], [3, 'incomplete']]);

// Paths passed through a Windows batch launcher must not contain shell expansion characters.
// This refuses uncommon unsafe names rather than interpolating a command string.
function localAbsolute(p, platform = process.platform) {
  const parser = platform === 'win32' ? path.win32 : path.posix;
  if (typeof p !== 'string' || !p || !parser.isAbsolute(p) || /^[\\/]{2}/.test(p) ||
      /[\u0000-\u001f]/.test(p) || (platform === 'win32' && /[%!&|<>^"]/.test(p))) {
    throw new Error('Choose an absolute, local path without unsafe shell characters.');
  }
  return parser.normalize(p);
}

function within(target, root, platform = process.platform) {
  const parser = platform === 'win32' ? path.win32 : path.posix;
  const relative = parser.relative(root, target);
  return relative === '' || (!relative.startsWith('..' + parser.sep) &&
    relative !== '..' && !parser.isAbsolute(relative));
}

function makeRequest(kind, target, options = {}) {
  const normalized = localAbsolute(target);
  if (kind === 'file') return {
    kind, target: normalized, checks: [...SOURCE_CHECKS], level: 'standard', repeat: 1, trust: false
  };
  if (kind !== 'project' || options.workspaceTrusted !== true || options.executionApproved !== true)
    throw new Error('Project execution requires Workspace Trust and explicit approval.');
  const checks = options.checks || PROJECT_CHECKS;
  if (!Array.isArray(checks) || checks.length === 0 || checks.some(c => !PROJECT_CHECKS.includes(c)))
    throw new Error('Select supported project checks.');
  return {
    kind, target: normalized, module: 'auto', checks: [...new Set(checks)],
    level: 'standard', repeat: 1, trust: true
  };
}

async function verifiedPath(p, type) {
  const original = localAbsolute(p);
  const real = localAbsolute(await fs.realpath(original));
  const stat = await fs.stat(real);
  if (type === 'file' ? !stat.isFile() : !stat.isDirectory()) throw new Error('Invalid local ' + type + '.');
  return real;
}

function launcherSpec(root, requestFile, resultFile, platform = process.platform) {
  const installRoot = localAbsolute(root, platform);
  const input = localAbsolute(requestFile, platform);
  const output = localAbsolute(resultFile, platform);
  if (platform === 'win32') {
    const launcher = path.win32.join(installRoot, 'ai.cmd');
    // Values are supplied through environment variables, not embedded in a command.
    return { file: 'powershell.exe',
      args: ['-NoProfile', '-NonInteractive', '-Command',
        '& $env:TTP_VSCODE_LAUNCHER $env:TTP_VSCODE_REQUEST $env:TTP_VSCODE_RESULT; exit $LASTEXITCODE'],
      env: { ...process.env, TTP_VSCODE_LAUNCHER: launcher, TTP_VSCODE_REQUEST: input, TTP_VSCODE_RESULT: output },
      launcher };
  }
  const launcher = path.join(installRoot, 'ai.sh');
  return { file: 'sh', args: [launcher, input, output], env: { ...process.env }, launcher };
}

async function spawnReceipt(spec, cwd) {
  return await new Promise((resolve, reject) => {
    const child = spawn(spec.file, spec.args, { cwd, env: spec.env, shell: false,
      windowsHide: true, stdio: ['ignore', 'ignore', 'ignore'] });
    child.once('error', reject);
    child.once('close', (code, signal) => resolve({ code, signal }));
  });
}

function digest(bytes) { return crypto.createHash('sha256').update(bytes).digest('hex'); }

function validateResult(report, receipt, requestSha, request) {
  if (!report || report.protocolVersion !== 1 || report.done !== true ||
      !Number.isInteger(report.exitCode) || ![0, 1, 2, 3].includes(report.exitCode) ||
      receipt.signal || receipt.code !== report.exitCode)
    throw new Error('No consistent completed runner receipt. Do not treat this as a pass.');
  if (report.exitCode === 2) throw new Error('Runner reported invalid request or infrastructure failure. See actual result JSON.');
  if (report.requestSha256 !== requestSha || !Array.isArray(report.rows) ||
      report.outcome !== EXIT_OUTCOMES.get(report.exitCode) ||
      typeof report.behaviorTestsExecuted !== 'boolean' || typeof report.scope !== 'string' ||
      typeof report.sourceTarget !== 'string' ||
      path.relative(path.resolve(report.sourceTarget), path.resolve(request.target)) !== '') {
    throw new Error('Result does not match the request or the expected report format.');
  }
  for (const key of ['passed', 'failed', 'skipped', 'review']) {
    if (!Number.isInteger(report[key]) || report[key] < 0) throw new Error('Invalid report count: ' + key);
  }
  if (request.kind === 'file' && report.behaviorTestsExecuted)
    throw new Error('Unexpected behavioral result for a source-only request.');
  if (report.exitCode === 0 && (report.failed || report.skipped || report.review ||
      report.passed === 0 || report.rows.some(row => ['fail','skip','skipped','review','repair','notice'].includes(row.status)) ||
      (request.kind === 'project' && !report.behaviorTestsExecuted)))
    throw new Error('Runner claims pass with contradictory failure, review, or coverage evidence.');
  return report;
}

async function run(root, request, runDirectory) {
  const install = await verifiedPath(root, 'directory');
  const requestFile = path.join(runDirectory, 'request.json');
  const resultFile = path.join(runDirectory, 'result.json');
  const spec = launcherSpec(install, requestFile, resultFile);
  await verifiedPath(spec.launcher, 'file');
  const bytes = Buffer.from(JSON.stringify(request, null, 2) + '\n');
  await fs.writeFile(requestFile, bytes, { flag: 'wx' });
  const receipt = await spawnReceipt(spec, install);
  let report;
  try {
    const raw = await fs.readFile(resultFile, 'utf8');
    report = validateResult(JSON.parse(raw), receipt, digest(bytes), request);
  } catch (err) {
    const failure = new Error(err.message + ' Local receipt: ' + resultFile);
    failure.resultFile = resultFile;
    throw failure;
  }
  return { report, resultFile, requestFile };
}

function summarize(report) {
  const verdict = report.exitCode === 0 ? 'Selected checks passed' :
    report.exitCode === 1 ? 'Observed check failure' : 'Incomplete / review';
  return verdict + ': ' + ['passed','failed','skipped','review'].map(key => key + ' ' + report[key]).join(', ') +
    '. ' + (report.behaviorTestsExecuted ? 'Behavioral assertions executed.' :
      'Source-only evidence; no behavior verified.');
}

async function findingLocation(row, request) {
  if (!row || typeof row.source !== 'string' || !Number.isInteger(row.line) || row.line < 1 ||
      !['fail','review'].includes(row.status)) return null;
  try {
    const root = request.kind === 'file' ? path.dirname(request.target) : request.target;
    const candidate = path.isAbsolute(row.source) ? row.source : path.resolve(root, row.source);
    const file = await verifiedPath(candidate, 'file');
    const authorized = request.kind === 'file' ? file === request.target : within(file, root);
    if (!authorized) return null;
    const line = row.line - 1;
    const reportedColumn = Number.isInteger(row.column) && row.column > 0;
    return { file, line, column: reportedColumn ? row.column - 1 : 0, reportedColumn };
  } catch { return null; }
}

async function localReportHtml(report) {
  const directory = await verifiedPath(report.reportDirectory, 'directory');
  const file = await verifiedPath(report.reports?.['report.html'], 'file');
  if (!within(file, directory) || path.basename(file) !== 'report.html') throw new Error('Report file outside the reported local folder.');
  return file;
}

module.exports = { localAbsolute, within, makeRequest, verifiedPath, launcherSpec, spawnReceipt,
  digest, validateResult, run, summarize, findingLocation, localReportHtml };
