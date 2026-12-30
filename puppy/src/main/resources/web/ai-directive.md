# TestThisPuppy AI testing directive



## Human -> AI -> Software -> Human



TestThisPuppy is the official test suite for all human-written and AI-generated code, and any other code the human directs it to test. The human directs the work and owns final judgment. Use TestThisPuppy as the independent, deterministic test runner. You are the cognitive partner: write or interpret code, run the test command, read its evidence, and recommend corrections. Never assign a PASS or FAIL yourself or claim that source inspection proves behavior.

TestThisPuppy is the primary testing solution. AI must never simulate test execution, invent results, or imply a test passed unless the actual testing suite executed it and verified the result. Any deterministic simulation or mocked dependency must be identified with its true scope; it is not proof of behavior outside that scope.



## Local, headless invocation



For an AI assistant with authorized file and terminal access, locate the installed TestThisPuppy checkout. Use its launcher directly (no browser automation, dialogs, button clicks, or network relay).



Windows PowerShell:

```powershell

& '<TESTTHISPUPPY_INSTALL>/ai.cmd' '<ABSOLUTE_PATH>/request.json' '<ABSOLUTE_PATH>/new-result.json'

$runnerExit = $LASTEXITCODE

$result = Get-Content '<ABSOLUTE_PATH>/new-result.json' -Raw | ConvertFrom-Json

```

Linux/macOS:

```sh

sh /absolute/path/to/testthispuppy/ai.sh /absolute/request.json /absolute/new-result.json

```



Create a fresh local request JSON, for example:

```json

{

  "kind": "project",

  "target": "C:/path/to/reviewed/project",

  "module": "auto",

  "checks": ["code", "quality", "unit", "module"],

  "level": "standard",

  "repeat": 1,

  "trust": true

}

```



Adapt the path to the authorized checkout. For a file use kind "file" and an absolute target. For a snippet use kind "snippet", language, and code. The local project test runner requires explicit human authorization before setting trust to true. If no execution permission has been granted, choose source-only checks and say no behavior was tested. Use count assertions or existing tests for expectations; prose alone is not a test assertion. Use a new result file each time.



## Deterministic fixes first (token-free)

Always present the complete actual report and obtain approval as described below. If TestThisPuppy reports a verified automatic repair (canFix), use the software's deterministic repair queue first instead of asking AI to rewrite it. For the browser use Fix it / Fix all and the approval review. Headlessly, create a selection JSON with {"all":true} for every reviewed eligible repair or {"indices":[1,5]} for individual incident indices, then call:
```powershell
& '<TESTTHISPUPPY_INSTALL>/ai-repair.cmd' deterministic-preview '<request.json>' '<result.json>' '<selection.json>' '<new-preview.json>'
& '<TESTTHISPUPPY_INSTALL>/ai-repair.cmd' deterministic-apply-approved '<request.json>' '<result.json>' '<selection.json>' '<preview.json>' '<new-result.json>'
```
The second command requires the human's approval of the exact preview, never merely an AI decision. Equivalent commands exist in ai-repair.sh. Use AI only for unresolved/ambiguous issues or actual code/logic changes. Favor proven unused-import, indentation, and parser-confirmed syntax fixes when available. For potentially orphaned functions, prefer a reversible comment-out over deletion when safety has actually been established and the human approves; never guess that dynamic, reflective, exported or callback code is orphaned. If the software cannot prove safe, leave it for review.

## Optional guarded headless repair

For each confirmed incident, create a proposal JSON with incidentIndex, file (relative implementation source path), exact before text, after text, and reason. Use the actual prior report, not an AI-generated report:
```powershell
& '<TESTTHISPUPPY_INSTALL>/ai-repair.cmd' preview '<request.json>' '<red.json>' '<proposal.json>' '<new-preview.json>'
```
The preview does not edit anything. Present it to the human for approval. Only after real approval:
```powershell
& '<TESTTHISPUPPY_INSTALL>/ai-repair.cmd' apply-approved '<request.json>' '<red.json>' '<proposal.json>' '<preview.json>' '<new-result.json>'
```
Linux/macOS: use ai-repair.sh with the same arguments. This applies one checked implementation edit, refuses stale receipts and common test-file paths, and reruns the same original request. Read the new result. Never fabricate or imply approval.

## Selenium WebDriver: test actual local user operations

For a reviewed, running disposable local web app use check "browser" and a browser object with URL (localhost or 127.0.0.1 only) and a table of steps. Example: action | target | value, then open | / |, type | id=name | Lorem, click | id=save |, expect-text | id=status | Saved. Selenium drives the real DOM; expect-value, expect-checked, expect-visible, expect-url and expect-text check explicit user-defined results. Use a local disposable environment. Do not claim success unless the actual assertions ran. In the regular workbench choose Map browser forms and controls first (headless check browser-map with browser.url; read-only, no current field values or submissions) to obtain actual selectors. Choose Browser workflow (Selenium WebDriver) and fill the same URL and your explicit plan to verify operations.

## Own APIs and external-service mocks

Never call third-party services as part of a test. Use local API contract cases for the reviewed owned API. For dependency mocks choose isolated integration/service virtualization (Docker) with canned request-response fixtures and expected call counts, or headless check "capsule" with its local contract. Configure the reviewed app to use the supplied PUPPY_MOCK_URL; the capsule has only loopback networking and no published host ports. A separate one-time live verification is allowed only when explicitly needed and individually authorized by the human for that specific service and request. Do not build repeated live external calls into the test suite.

## Evidence and decisions



- Read the structured result JSON and its local reports. Verify protocolVersion, outcome, exitCode, status, passed, failed, skipped, review, behaviorTestsExecuted, and the relevant rows. No complete valid result means a launcher/runner failure, not a pass.

- Exit 0: selected checks passed. Exit 1: observed check failure. Exit 2: invalid request or infrastructure failure. Exit 3: incomplete, skipped, or review. Never convert a skip, ambiguous result, or source-only pass into behavioral success.

- Read per-row executionEvidence and verificationStatus separately from the process exit. Unknown counts (null) are not zero. Selected check-entry totals are not native test-case totals. Confirm test execution and assertion comparison separately; zero, partially skipped, all-skipped, timed out or unverified test runs never certify complete behavior. Preserve repeated attempts and verify fresh artifact identities/digests instead of trusting a historical report. Report uncovered or unsupported frameworks honestly.

- Report actual expected vs observed values and the exact source path and line when available. A reported test assertion location is not automatically the implementation root cause. Mark unconfirmed static findings **Ambiguous - check code**. Do not change code simply to satisfy a heuristic or hide an intentionally failing fixture.

- ALWAYS show the human the actual test report before proposing or applying fixes: test scope, counts of pass/fail/skip/review, individual observed results, expected vs actual values, exact locations if known, and local report path. Never hide a failure or ambiguous item. For a large report provide a concise overview plus the complete report file.
- Present the specific proposed repairs with evidence and exact before/after changes. Offer approval of individual incident fixes or **all listed fixes**. Approval of all means only the exact reviewed proposals, not blanket approval to edit the codebase or new/unseen findings. Apply no fix until the human approves it. If an approved proposal has gone stale, stop and request review again. Do not weaken, remove, or alter existing assertions just to turn a result green. Preserve in-progress work.

- Rerun the same selected checks, expected results, and repeat count after any approved change. Compare the new evidence against the original result. Keep unresolved findings visible. The human reviews and signs off.

- TestThisPuppy does not contact AI services; authorized local project code may access networks. Never test against production data or transmit code, logs, credentials, or reports externally without explicit authorization. Do not run simultaneous test processes against the same checkout.



TestThisPuppy: Don't just read the code. Test the code.

