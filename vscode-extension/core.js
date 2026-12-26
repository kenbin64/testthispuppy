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
      report.rows.some(row => !row || typeof row !== 'object') ||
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
      report.passed === 0 || report.rows.some(row => ['fail','skip','skipped','review','repair','notice'].includes(row.status))))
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

const EXECUTION = new Set(['NOT_RUN','COMPLETED','FAILED_TO_START','TIMED_OUT','BLOCKED','UNKNOWN']);
const VERIFICATION = new Set(['VERIFIED','FAILED','INCOMPLETE','UNVERIFIED']);
const COUNTS = ['discovered','passed','failed','skipped','todo','cancelled'];

function evidenceMode(report) {
  return Object.hasOwn(report, 'verificationStatus') || report.rows.some(row => Object.hasOwn(row, 'executionEvidence'));
}

// Treat counts as test cases, not as the runner/static check rows counted by the receipt.
// Never infer case counts, execution or coverage from a process exit code.
function executionEvidence(row) {
  const e = row?.executionEvidence;
  if (!e || !EXECUTION.has(e.executionStatus) || !VERIFICATION.has(e.verificationStatus) ||
      typeof e.runner !== 'string' || !e.runner || typeof e.confirmedTestsExecuted !== 'boolean' ||
      !e.counts || !COUNTS.every(k => Object.hasOwn(e.counts, k) &&
        (e.counts[k] === null || (Number.isSafeInteger(e.counts[k]) && e.counts[k] >= 0)))) return null;
  const c = e.counts;
  const tests = (c.passed || 0) + (c.failed || 0);
  const anyCases = COUNTS.some(k => c[k] !== null);
  const missing = c.discovered !== null && c.passed !== null && c.failed !== null &&
    c.discovered > c.passed + c.failed;
  const partial = missing || ['skipped','todo','cancelled'].some(k => c[k] > 0);
  const contradictory = (e.confirmedTestsExecuted && (!['COMPLETED','TIMED_OUT'].includes(e.executionStatus) || tests === 0)) ||
    (!e.confirmedTestsExecuted && tests > 0) ||
    (c.discovered !== null && c.discovered < tests) ||
    (e.verificationStatus === 'VERIFIED' && (e.executionStatus !== 'COMPLETED' || c.failed > 0 ||
      (anyCases && !e.confirmedTestsExecuted) ||
      (e.confirmedTestsExecuted && !(c.discovered > 0 && c.discovered === c.passed &&
        c.failed === 0 && c.skipped === 0 && !partial)))) ||
    (e.verificationStatus === 'FAILED' && e.confirmedTestsExecuted && !(c.failed > 0));
  return { ...e, partial, contradictory, anyCases, counts: c };
}

function rowPresentation(row, report) {
  const legacy = !evidenceMode(report);
  const e = executionEvidence(row);
  const conflict = Boolean(e && e.confirmedTestsExecuted && report.behaviorTestsExecuted !== true);
  const name = row.name || row.check || 'Check';
  const raw = String(row.status || 'unknown');
  const sourceDiagnostic = raw === 'fail' && row.locationKind === 'source-diagnostic' &&
    typeof row.source === 'string' && Number.isInteger(row.line) && row.line > 0;
  // Detailed findings may omit executionEvidence; preserve an actual parser diagnostic
  // only when a failed independently evidenced source check supports the finding.
  const corroboratedSourceFailure = sourceDiagnostic && report.rows.some(other => {
    if (other === row || other.status !== 'fail' || !['code','quality'].includes(other.kind || other.check)) return false;
    const proof = executionEvidence(other);
    return proof && !proof.contradictory && proof.executionStatus === 'COMPLETED' &&
      proof.verificationStatus === 'FAILED' && !proof.confirmedTestsExecuted && !proof.anyCases;
  });
  const legacySourceFailure = legacy && sourceDiagnostic;
  let label, icon = 'warning', confirmedFailure = false;
  if (legacy) {
    label = 'legacy ' + raw + ' (test evidence unavailable)';
    if (legacySourceFailure) { icon = 'error'; confirmedFailure = true; }
  } else if (!e && corroboratedSourceFailure) {
    label = 'observed source diagnostic (not test cases)';
    icon = 'error';
    confirmedFailure = true;
  } else if (!e || e.contradictory || conflict) {
    label = 'unverified evidence';
  } else if (e.verificationStatus === 'FAILED' && raw === 'fail' &&
      (e.confirmedTestsExecuted || (!e.anyCases && e.executionStatus === 'COMPLETED'))) {
    label = e.confirmedTestsExecuted ? 'confirmed test failure' : 'observed check failure';
    confirmedFailure = true;
    icon = 'error';
  } else if (['FAILED_TO_START','TIMED_OUT','BLOCKED','UNKNOWN'].includes(e.executionStatus)) {
    label = 'runner ' + e.executionStatus.toLowerCase().replaceAll('_',' ') + ' / not verified';
  } else if (e.verificationStatus === 'INCOMPLETE' || e.partial || ['skip','skipped'].includes(raw)) {
    label = 'incomplete / skipped';
    icon = 'circle-slash';
  } else if (e.verificationStatus === 'VERIFIED' && raw === 'pass') {
    label = e.confirmedTestsExecuted ? 'verified test cases' : 'verified check (not test cases)';
    icon = 'pass';
  } else {
    label = raw === 'fail' ? 'reported runner/check failure; tests unverified' :
      'unverified / review';
  }
  const counts = e ? COUNTS.map(k => k + ' ' + (e.counts[k] === null ? 'unknown' : e.counts[k])).join(', ') : '';
  const detail = [String(row.detail || ''), e && ('Runner: ' + e.runner),
    e && ('Execution: ' + e.executionStatus + '; verification: ' + e.verificationStatus),
    e && ('Confirmed test execution: ' + (e.confirmedTestsExecuted && !e.contradictory && !conflict ? 'yes' : 'no')),
    e && ('Individual assertion execution confirmed: ' + (e.assertionExecutionConfirmed === true && e.confirmedTestsExecuted && !e.contradictory && !conflict ? 'yes' :
      e.assertionExecutionConfirmed === false ? 'no' : 'unknown')),
    e && ('Reported test cases: ' + (e.anyCases ? counts : 'all unknown')), e && e.reason, !e && (corroboratedSourceFailure ? 'Detailed source finding corroborated by the failed source check. No test execution implied.' :
      'No structured execution evidence for this row.')].filter(Boolean).join('\n');
  const description = [Number.isInteger(row.line) && 'line ' + row.line,
    e && e.runner, e && e.anyCases && counts].filter(Boolean).join(' | ');
  return { label: '[' + label + '] ' + name, icon, detail, description, confirmedFailure,
    verified: icon === 'pass', confirmedTestsExecuted: Boolean(e && !e.contradictory && !conflict && e.confirmedTestsExecuted) };
}

function summarize(report, request) {
  const legacy = !evidenceMode(report);
  const presentations = report.rows.map(row => rowPresentation(row, report));
  const count = presentations.filter(row => row.confirmedTestsExecuted).length;
  const selectedNative = request?.kind === 'project' && request.checks.some(c => ['unit','module'].includes(c));
  const verified = !legacy && report.verificationStatus === 'VERIFIED' && report.exitCode === 0 &&
    presentations.length > 0 && presentations.every(row => row.verified) &&
    (!selectedNative || count > 0) && (report.behaviorTestsExecuted === (count > 0));
  const verdict = report.exitCode === 1 || report.verificationStatus === 'FAILED'
    ? 'Reported check failure' : verified ? 'Selected checks verified' : legacy && report.exitCode === 0
      ? 'Legacy selected checks passed; structured evidence unavailable' : 'Incomplete / unverified';
  const checkCounts = ['passed','failed','skipped','review'].map(key => key + ' ' + report[key]).join(', ');
  const coverage = legacy
    ? (report.behaviorTestsExecuted ? 'Legacy behavior flag reported; test-case execution/counts not independently evidenced.' :
      'No confirmed test execution (legacy receipt).')
    : count > 0 ? count + ' evidence row(s) report confirmed test execution; see per-runner test-case counts.' :
      'No confirmed test execution; check counts are not test-case counts.';
  return verdict + ': reported check counts: ' + checkCounts + '. ' + coverage;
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
  digest, validateResult, run, summarize, evidenceMode, executionEvidence, rowPresentation, findingLocation, localReportHtml };
