'use strict';
const vscode = require('vscode');
const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');
const core = require('./core');

function activate(context) {
  const diagnostics = vscode.languages.createDiagnosticCollection('testthispuppy');
  const events = new vscode.EventEmitter();
  const output = vscode.window.createOutputChannel('TestThisPuppy');
  let current = null;
  let busy = false;
  let errorReceipt = null;
  const commands = [
    ['checkActiveFile', 'Check active file (source only)'],
    ['testProject', 'Run selected project tests'],
    ['openJson', 'Open actual JSON result'],
    ['openHtml', 'Open local HTML report'],
    ['copyDirective', 'Copy AI testing directive'],
    ['configureRunner', 'Configure local runner']
  ];
  const provider = {
    onDidChangeTreeData: events.event,
    getTreeItem(value) { return value; },
    getChildren() {
      const entries = commands.map(([command, label]) => {
        const item = new vscode.TreeItem(label);
        item.command = { command: 'testthispuppy.' + command, title: label };
        return item;
      });
      if (busy) entries.unshift(new vscode.TreeItem('Running local deterministic checks...'));
      if (!current) {
        if (errorReceipt) entries.unshift(new vscode.TreeItem('Runner failed. Open actual receipt if available.'));
        return entries;
      }
      entries.unshift(new vscode.TreeItem(core.summarize(current.report, current.request)));
      for (const row of current.report.rows) {
        const presentation = core.rowPresentation(row, current.report);
        const item = new vscode.TreeItem(presentation.label);
        item.description = presentation.description;
        item.tooltip = presentation.detail;
        item.contextValue = presentation.confirmedFailure ? 'ttpFailedRow' : 'ttpRow';
        item.iconPath = new vscode.ThemeIcon(presentation.icon);
        item.command = { command: 'testthispuppy.showFinding', title: 'View reported finding', arguments: [row.index] };
        item.incidentIndex = row.index;
        entries.push(item);
      }
      return entries;
    }
  };
  context.subscriptions.push(diagnostics, events, output,
    vscode.window.registerTreeDataProvider('testthispuppy.results', provider));

  function register(name, handler) {
    context.subscriptions.push(vscode.commands.registerCommand('testthispuppy.' + name, async (...args) => {
      try { return await handler(...args); }
      catch (error) {
        const text = String(error.message || error);
        output.appendLine(text);
        // A single error is reported, not transformed into a failed test assertion.
        void vscode.window.showErrorMessage('TestThisPuppy: ' + text);
        return undefined;
      }
    }));
  }

  async function configuredRoot() {
    const global = vscode.workspace.getConfiguration('testthispuppy').inspect('runnerRoot')?.globalValue;
    if (!global) throw new Error('Use Configure Local Runner first. A reviewed TestThisPuppy installation is required.');
    return core.verifiedPath(global, 'directory');
  }

  register('configureRunner', async () => {
    const folder = await vscode.window.showOpenDialog({
      canSelectFiles: false, canSelectFolders: true, canSelectMany: false,
      title: 'Choose your reviewed local TestThisPuppy installation'
    });
    if (!folder?.length || folder[0].scheme !== 'file') return;
    const root = await core.verifiedPath(folder[0].fsPath, 'directory');
    const filename = process.platform === 'win32' ? 'ai.cmd' : 'ai.sh';
    await core.verifiedPath(path.join(root, filename), 'file');
    const accepted = await vscode.window.showWarningMessage('Use this reviewed local launcher?',
      { modal: true, detail: path.join(root, filename) + '\nThe extension does not download or install the runner.' },
      'Use this runner');
    if (accepted !== 'Use this runner') return;
    await vscode.workspace.getConfiguration('testthispuppy').update('runnerRoot', root, vscode.ConfigurationTarget.Global);
  });

  async function execute(request, root) {
    if (busy) throw new Error('A local run is already active. Wait for its receipt.');
    busy = true;
    current = null;
    errorReceipt = null;
    diagnostics.clear();
    events.fire(undefined);
    try {
      if (vscode.env.uiKind !== vscode.UIKind.Desktop || vscode.env.remoteName)
        throw new Error('This extension requires a local desktop VS Code host.');
      // VS Code may label local user-data storage with a virtual URI scheme.
      // The desktop host exposes its local filesystem path via globalStoragePath.
      const storage = core.localAbsolute(context.globalStoragePath || context.globalStorageUri.fsPath);
      await fs.mkdir(storage, { recursive: true });
      const localStorage = await core.verifiedPath(storage, 'directory');
      const dir = await fs.mkdtemp(path.join(localStorage, 'run-'));
      const started = Date.now();
      const result = await vscode.window.withProgress({
        location: vscode.ProgressLocation.Notification,
        title: 'TestThisPuppy: running local selected checks', cancellable: false
      }, () => core.run(root, request, dir));
      current = { ...result, request, root, started };
      await publishDiagnostics(current);
      const summary = core.summarize(result.report, request);
      output.appendLine(summary + '\nActual result: ' + result.resultFile);
      void vscode.window.showInformationMessage('TestThisPuppy: ' + summary);
      return { report: result.report, resultFile: result.resultFile };
    } catch (error) {
      errorReceipt = error.resultFile || null;
      throw error;
    } finally {
      busy = false;
      events.fire(undefined);
    }
  }

  register('checkActiveFile', async () => {
    const doc = vscode.window.activeTextEditor?.document;
    if (!doc || doc.uri.scheme !== 'file' || doc.isUntitled || doc.isDirty)
      throw new Error('Open and save a local source file first. The runner checks saved source only.');
    const target = await core.verifiedPath(doc.uri.fsPath, 'file');
    const root = await configuredRoot();
    return execute(core.makeRequest('file', target), root);
  });

  register('testProject', async () => {
    if (!vscode.workspace.isTrusted) throw new Error('Project execution requires a trusted VS Code workspace.');
    const folders = (vscode.workspace.workspaceFolders || []).filter(f => f.uri.scheme === 'file');
    if (!folders.length) throw new Error('Open a local workspace folder first.');
    const choice = folders.length === 1 ? folders[0] :
      (await vscode.window.showQuickPick(folders.map(folder => ({
        label: folder.name, description: folder.uri.fsPath, folder
      })), { placeHolder: 'Choose the reviewed project' }))?.folder;
    if (!choice) return;
    const picked = await vscode.window.showQuickPick([
      { label: 'Source code', check: 'code', picked: true },
      { label: 'Source quality', check: 'quality', picked: true },
      { label: 'Native unit tests', check: 'unit', picked: true },
      { label: 'Native module checks', check: 'module', picked: true }
    ], { canPickMany: true, placeHolder: 'Select deterministic checks' });
    if (!picked?.length) return;
    const target = await core.verifiedPath(choice.uri.fsPath, 'directory');
    const root = await configuredRoot();
    const checks = picked.map(item => item.check);
    const approval = await vscode.window.showWarningMessage('Authorize this local project run?',
      { modal: true, detail: 'Project: ' + target + '\nRunner: ' + root +
        '\nChecks: ' + checks.join(', ') +
        '\nProject-native checks may execute existing project code with your account permissions. Do not use production data.' },
      'Run reviewed project');
    if (approval !== 'Run reviewed project' || !vscode.workspace.isTrusted) return;
    return execute(core.makeRequest('project', target, {
      workspaceTrusted: true, executionApproved: true, checks
    }), root);
  });

  async function reportedLocation(row, run) {
    const loc = await core.findingLocation(row, run.request);
    if (!loc) return null;
    const fileUri = vscode.Uri.file(loc.file);
    const changed = vscode.workspace.textDocuments.some(doc => doc.uri.fsPath === loc.file && doc.isDirty);
    if (changed || (await fs.stat(loc.file)).mtimeMs > run.started) return null;
    const doc = await vscode.workspace.openTextDocument(fileUri);
    if (loc.line >= doc.lineCount) return null;
    const line = doc.lineAt(loc.line);
    if (loc.column > line.text.length) return null;
    const end = Math.min(loc.column + 1, line.text.length);
    return { fileUri, doc, range: new vscode.Range(loc.line, loc.column, loc.line, end), loc };
  }

  async function publishDiagnostics(run) {
    const groups = new Map();
    for (const row of run.report.rows) {
      try {
        const reported = await reportedLocation(row, run);
        if (!reported) continue;
        const presentation = core.rowPresentation(row, run.report);
        const diagnostic = new vscode.Diagnostic(reported.range,
          presentation.label + ': ' +
          String(row.detail || '') + (row.locationKind === 'test-assertion' ?
            ' (Reported assertion location, not an established implementation root cause.)' : '') +
          (!reported.loc.reportedColumn ? ' (Column not reported; line marked.)' : ''),
          presentation.confirmedFailure ? vscode.DiagnosticSeverity.Error : vscode.DiagnosticSeverity.Warning);
        diagnostic.source = 'TestThisPuppy';
        diagnostic.code = String(row.index);
        const key = reported.fileUri.toString();
        if (!groups.has(key)) groups.set(key, { uri: reported.fileUri, list: [] });
        groups.get(key).list.push(diagnostic);
      } catch { /* Actual evidence remains available in the JSON report. */ }
    }
    for (const { uri, list } of groups.values()) diagnostics.set(uri, list);
  }

  register('showFinding', async index => {
    if (!current) throw new Error('No completed run.');
    const row = current.report.rows.find(x => x.index === index);
    if (!row) return;
    const reported = await reportedLocation(row, current);
    if (reported) return vscode.window.showTextDocument(reported.doc, { selection: reported.range });
    const result = await vscode.workspace.openTextDocument(vscode.Uri.file(current.resultFile));
    return vscode.window.showTextDocument(result);
  });

  register('openJson', async () => {
    const file = current?.resultFile || errorReceipt;
    if (!file) throw new Error('No result is available.');
    return vscode.window.showTextDocument(await vscode.workspace.openTextDocument(vscode.Uri.file(file)));
  });

  register('openHtml', async () => {
    if (!current) throw new Error('No completed report is available.');
    const file = await core.localReportHtml(current.report);
    // Only a user-invoked command opens the actual local report; no automatic browser use.
    return vscode.env.openExternal(vscode.Uri.file(file));
  });

  register('copyDirective', async () => {
    const root = await configuredRoot();
    const file = await core.verifiedPath(path.join(root, 'puppy', 'src', 'main', 'resources', 'web', 'ai-directive.md'), 'file');
    if (!core.within(file, root)) throw new Error('Directive is outside the selected installation.');
    const directive = await fs.readFile(file, 'utf8');
    await vscode.env.clipboard.writeText(directive);
    void vscode.window.showInformationMessage('Copied the installed TestThisPuppy AI directive locally.');
  });

  register('draftTicket', async item => {
    if (!current) throw new Error('No completed run. Run checks first.');
    const failures = current.report.rows.filter(row => core.rowPresentation(row, current.report).confirmedFailure && Number.isInteger(row.index));
    if (!failures.length) throw new Error('No confirmed failed check. Unverified, incomplete or skipped runner results are not issue drafts.');
    const selected = Number.isInteger(item?.incidentIndex) ? failures.find(row => row.index === item.incidentIndex) :
      (await vscode.window.showQuickPick(failures.map(row => ({
        label: String(row.name || row.check), description: 'Incident ' + row.index, row
      })), { placeHolder: 'Choose the reported failed check to draft locally' }))?.row;
    if (!selected) return;
    // Native ticket builder is installed with the runner. Import only its deterministic draft function.
    const file = await core.verifiedPath(path.join(current.root, 'tickets', 'tickets.mjs'), 'file');
    if (!core.within(file, current.root)) throw new Error('Ticket builder is outside the selected installation.');
    const { pathToFileURL } = require('node:url');
    const builder = await import(pathToFileURL(file).href);
    const draft = builder.draftFromReport(current.report, selected.index);
    const draftPath = path.join(path.dirname(current.resultFile), 'ticket-draft-' + crypto.randomUUID() + '.json');
    await fs.writeFile(draftPath, JSON.stringify(draft, null, 2) + '\n', { flag: 'wx' });
    void vscode.window.showInformationMessage('Local draft only. Review for confidential data. Nothing submitted.');
    await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(vscode.Uri.file(draftPath)));
    return draftPath;
  });

  // Clear stale diagnostics as edits occur; the unchanged receipt remains available.
  context.subscriptions.push(vscode.workspace.onDidChangeTextDocument(event => diagnostics.delete(event.document.uri)));
  return { getLatest: () => current };
}
module.exports = { activate, deactivate() {} };
