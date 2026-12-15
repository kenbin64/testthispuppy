# Windows desktop checks

TestThisPuppy can run a declarative Windows UI Automation scenario against a locally installed desktop app. The target app launches visibly in the current interactive Windows session. The runner can locate windows and controls by title, UI Automation name, automation ID, and control type; click, double-click, invoke, drag one control onto another, press a key or shortcut, or set a field value; wait for a control; and check that the target process remains open.

Desktop tests execute the target program. Review the scenario and executable before running it, then provide the explicit `--trust` flag:

```powershell
check.cmd desktop C:\path\to\desktop-scenario.json --trust --out C:\path\to\qa-report
```

The command requires Windows, .NET 10 SDK, an interactive desktop session, and a built TestThisPuppy Maven module. The runner closes only the process it started. By default, it gives the target a fresh temporary `%LOCALAPPDATA%` folder. For apps that use a different configurable data root, set `isolatedAppDataEnvironmentVariable` in the scenario to the environment variable the app honors. Temporary data is removed after a passing run; set `preserveLocalAppDataOnFailure` to keep it for diagnosis. The runner checks the resolved cleanup path before deleting it.

## Scenario format

```json
{
  "executable": "C:/path/to/App.exe",
  "arguments": [],
  "workingDirectory": "C:/path/to",
  "windowTitle": "Main window title",
  "startupTimeoutSeconds": 30,
  "closeProcessWhenFinished": true,
  "isolateLocalAppData": true,
  "preserveLocalAppDataOnFailure": true,
  "isolatedAppDataEnvironmentVariable": "APP_DATA_ROOT",
  "steps": [
    { "action": "doubleClick", "name": "Open details", "controlType": "Text" },
    { "action": "dragDrop", "sourceAutomationId": "QueueSingerName", "targetAutomationId": "SingerMessageText" },
    { "action": "assertWindow", "titleContains": "Details" },
    { "action": "assertText", "windowTitleContains": "Details", "name": "Expected text" },
    { "action": "assertProcessRunning" }
  ]
}
```

`executable` and `workingDirectory` may be absolute or relative to the scenario file. Each step may use `timeoutSeconds`. Element matching can use `name`, `automationId`, `controlType`, `textContains`, or `containsName`; `windowTitleContains` selects the target window to search. `dragDrop` requires `sourceAutomationId` and `targetAutomationId` and sends a visible mouse drag between the controls' on-screen centers. `click`, `doubleClick`, `invoke`, and `pressKey` may include `expectedWindowTitleContains`, so the action passes only after the expected window becomes visible. `pressKey` accepts a key such as `Tab`, `Enter`, `F8`, or a shortcut such as `Alt+S`. Supported actions are `waitForWindow`, `assertWindow`, `assertProcessRunning`, `waitForElement`, `click`, `doubleClick`, `dragDrop`, `invoke`, `pressKey`, `setValue`, `assertText`, and `wait` (`milliseconds`). Steps stop after the first failure. TestThisPuppy writes the normal JSON and HTML reports plus `desktop-results.json` and `desktop-runner.log` under the chosen output folder. Timeout details list the target's visible and offscreen window titles. For isolated failures, the runner copies the app's local JSONL diagnostic logs into the report folder. Failure details can contain a full stack trace; review reports before sharing them.

These checks exercise desktop behavior through Windows UI Automation. They do not assert pixels, audio quality, external hardware, or every Windows configuration. Add application-specific checks for requirements UI Automation cannot observe.
