# TestThisPuppy: local AI integration (no UI)

**Human -> AI -> Software -> Human.** The human approves the target and execution.
An AI coding assistant that has local file and terminal access can call TestThisPuppy directly.
The software executes the configured parsers, quality rules, and project test runners.
AI reads the evidence, explains it, and proposes repairs. It never supplies test verdicts.

TestThisPuppy is the primary testing solution. AI must never simulate test execution, invent results, or imply a test passed unless the actual testing suite executed it and verified the result. Any deterministic simulation or mocked dependency must be identified with its true scope; it is not proof of behavior outside that scope.
TestThisPuppy does not open a browser, prompt for a file, click buttons, contact an AI service,
or automatically change source code in this mode.

## Call the local runner

The same workbench engines and preflight run behind the scenes. Java 21+, Maven, and the
language's existing local toolchain/dependencies are required; build the checkout normally
before first use. The launcher runs Maven offline and requires an existing local Maven cache.
A request and a **new** result JSON file must have absolute local paths.
The output file's parent directory must exist. The runner refuses to overwrite an existing result.

Windows PowerShell:

```powershell
& 'C:\projects\testthispuppy\ai.cmd' 'C:\work\ttp-request.json' 'C:\work\ttp-result-001.json'
$exit = $LASTEXITCODE
$result = Get-Content 'C:\work\ttp-result-001.json' -Raw | ConvertFrom-Json
$result.rows
```

Linux/macOS:

```sh
sh /path/to/testthispuppy/ai.sh /absolute/request.json /absolute/new-result.json
```

Request JSON (adapt the path to the user's authorized checkout):

```json
{
  "kind": "project",
  "target": "C:/projects/testthispuppy/examples/puppy-sample/buggy-app",
  "module": "node",
  "checks": ["code", "quality", "unit", "module"],
  "trust": true,
  "level": "standard",
  "repeat": 1
}
```

For a file use `"kind": "file", "target": "..."`; for a snippet use
`"kind": "snippet", "language": "javascript", "code": "..."`.
Project default checks include unit and module; a file/snippet defaults to code and quality.
Accepted check names: code, quality, unit, module, mutation, libraries, expected.
Mutation requires a configured PIT Maven project; local library advisories are skipped.
Project scripts are executed only with the explicit JSON boolean `"trust": true` and human
authorization for the target. Otherwise remove the execution checks intentionally.
An `expected` field accepts count assertions such as `"failed=0, review=0"`; free text is a review
note and not a verified expectation. No code or blank source aborts without a test run.
Remote targets and arbitrary command fields aren't accepted. Do not run builds/tests against
production data; don't run two test processes against the same checkout simultaneously.

## Results contract, version 1

Read the result JSON, not the Maven console text. It records `protocolVersion`, `outcome`,
`exitCode`, totals `passed`, `failed`, `skipped`, `review`, `behaviorTestsExecuted`,
`scope`, individual `rows` (including observed messages and known source locations),
events, and absolute paths to the local report artifacts. A rejected request may have only
`outcome`, `error`, and `exitCode`. If no complete JSON exists, report a launch/infrastructure
failure rather than guessing.

| Exit | Meaning |
| --- | --- |
| 0 | Selected checks passed; read scope, not a guarantee of defect-free software |
| 1 | A selected check failed, see actual evidence |
| 2 | Invalid request / runner failure |
| 3 | Review, skipped/incomplete checks, or project behavior not tested |

### Execution evidence (backward-compatible additions)

Keep protocol version 1 and its existing row/check totals. The result additionally provides
verificationStatus and per-row executionEvidence with executionStatus,
verificationStatus, runner, counts (discovered, passed, failed, skipped, todo,
cancelled), confirmedTestsExecuted, nullable assertionExecutionConfirmed, reason,
and local artifact hashes when available. JSON null means unknown, not zero.

A completed process can have unverified test execution. Native test cases that ran are
not necessarily proof of a measured assertion count. An explicitly compared expected/actual
result provides stronger assertion evidence. Zero, all-skipped, partially skipped or
unsupported native test evidence is incomplete. Timeouts are recorded explicitly and
do not imply a comparison occurred. A failed assertion or observed runtime failure
remains a failure; an earlier failed repetition cannot be erased by a later passing one.

The top-level totals count selected check entries, not individual native tests. Inspect
per-runner counters and artifact identities for individual cases; do not sum duplicated
suite/report records or confuse repetitions with unique tests. The runner retains fresh
per-attempt output and digests; historical reports without corroborating typed evidence
are not certification. Logs and artifact paths stay local. Trusted project code can
still access resources allowed by the operating system; structured report validation
is not a security sandbox or cryptographic attestation against malicious project code.
The independent certification harness documents supported scenarios and gaps.

A REVIEW or ambiguous finding is not a confirmed error. A SKIP is not a pass. A parser error,
test assertion failure, or unsuccessful build is an observed failure of that check, not proof
that the reported line is always the root cause. A successful source-only check does not validate
behavior. Reports and their copies remain local; the AI client may transmit what it reads
according to its own configuration, so review and limit shared data. Trusted code/toolchains
can themselves access the network.

## Instructions for the AI assistant

1. Ask the human to define the intended behavior and authorize the target and test execution.
2. Invoke the runner with a local request JSON and a fresh result file. Do not recreate the
   checks, assert success from code inspection, or substitute model judgment.
3. Read the returned evidence. Present one incident at a time by default: exact file/line when
   known, observed/expected behavior, status, proposed correction. Label uncertainty
   **Ambiguous - check code**. If there is no source location, say so.
4. Do not edit tests merely to make them green. Recommend the smallest appropriate code fix;
   get the human's approval before changing code. Preserve their existing work.
5. Rerun the same request against the reviewed correction using a new result path, and compare
   actual reports. Let the human sign off. Do not confuse incomplete checks with all-green.

The workbench's **Copy AI directive** button copies the [reusable Markdown directive](../puppy/src/main/resources/web/ai-directive.md), with the installed launcher path when known, for AGENTS.md, CLAUDE.md, or another project instruction file. Local launchers use separate Maven build output beneath target to avoid IDE class-file conflicts.

## Optional guarded repair, then rerun

An AI with authorized local file access may propose one implementation correction in a local JSON
file. This is not an AI verdict: the original failed/incomplete report must exist and match the exact
request SHA-256. The proposal refers to its actual incident index.

```json
{
  "incidentIndex": 0,
  "file": "cart.cjs",
  "before": "subtotalCents += line.priceCents;",
  "after": "subtotalCents += line.priceCents * line.quantity;",
  "reason": "The original assertion expected 1083 cents, observed 541; the implementation ignored quantity."
}
```

Windows, use the five files with absolute local paths:
```powershell
& '<install>/ai-repair.cmd' preview '<request.json>' '<red.json>' '<proposal.json>' '<new-preview.json>'
```
Preview saves the exact file, line, before/after, reason and hashes. **It never writes the source.**
The human reviews it. After actual human approval:
```powershell
& '<install>/ai-repair.cmd' apply-approved '<request.json>' '<red.json>' '<proposal.json>' '<preview.json>' '<new-green-result.json>'
```
Linux/macOS use `sh /absolute/install/ai-repair.sh` with the same arguments.

The command verifies the original report, request, proposed text and preview; refuses stale source,
out-of-scope paths, common test folders/names, and build manifests; writes one existing text file
atomically via the local editor; then automatically executes the *unchanged* request.
The new result records whether the edit was applied and the actual test verdict. An application-level
failure after an approved repair does not silently undo it. The human may inspect results and choose
another repair. The interface cannot authenticate who ran the command: the AI must not invoke
`apply-approved` merely because a preview exists. It must have the human's actual approval.
The local report and source never need to go to a remote service.

## Selenium workflow tests from the workbench or AI command

For an already-running, reviewed disposable local app choose Browser workflow in the regular
folder-testing dialog, enter its loopback URL and specify your step table. AI may pass the same
settings using check "browser" and a browser JSON object:

```json
{"kind":"project","target":"C:/path/to/reviewed/local/app","checks":["browser"],"trust":true,
 "browser":{"url":"http://127.0.0.1:8080/","steps":"action | target | value\nopen | / |\ntype | id=customer | Lorem\nclick | id=save |\nexpect-text | id=status | Saved"}}
```

Supported steps: open, type, select (HTML option value), check, uncheck, click, expect-text,
expect-no-text, expect-value, expect-checked (true/false), expect-visible, expect-url.
Targets are id=, name=, or CSS selectors. Open and URL assertions use local paths; empty
target on open means the supplied URL. Text assertions with empty selector use body.
Each step is recorded separately. At least one explicit assertion is required. A failed
step stops the workflow, saves a screenshot in the local report directory, and explicitly
skips remaining steps. Selenium opens a fresh headless Chrome browser, not the user's usual
profile. A missing Chrome/WebDriver is an explicit skip, not a pass. User must explicitly
authorize trusted project execution. Do not test against a live production service; local
app code itself can make network calls. Browser operations alone do not prove backend persistence.

Always present the full report or complete report path and a readable summary to the human before recommending code changes. Offer approval of individual proposed repairs or all explicitly enumerated proposals. An approval for all reviewed items authorizes those exact corrections only. Run sequentially, revalidate each preview and stop if the source, proposal, request or incident changes; newly discovered issues require new approval.

## Token-free deterministic repair queue first

Use selection JSON {"all":true} for all reported eligible items or {"indices":[1,5]} for selected items.
Run ai-repair.cmd deterministic-preview REQUEST REPORT SELECTION NEW-PREVIEW. Review the exact
deterministic before/after lines. Only after explicit human approval call
ai-repair.cmd deterministic-apply-approved REQUEST REPORT SELECTION PREVIEW NEW-RESULT.
This reuses the same SourceQuality engine as Fix all in the UI, groups edits per file, refuses
stale previews, writes only approved verified repairs, does not contact an AI, and reruns the
original request. Use AI only for other code changes. Never silence an uncertain orphan or
invent a missing token merely to produce a green result. Commenting out a confirmed unused
function is preferable to deleting it, but dynamic uses require human review.

## Explicit human- or AI-drafted unit cases (Node CommonJS)

The regular unit test dialog supports the existing native framework suite, or explicit named JSON
cases for a reviewed local CommonJS export. An AI prompt can draft candidate tests, but the human
reviews the expected behavior before execution. With the unit check selected, the headless request
may include:
```json
{"kind":"project","target":"C:/path/to/app","module":"node","trust":true,"checks":["unit"],
"unitCases":{"file":"cart.cjs","exportName":"checkout","cases":[
{"name":"two units","args":[[{"priceCents":500,"quantity":2}]],"expected":{"subtotalCents":1000,"taxCents":83,"totalCents":1083}},
{"name":"invalid quantity","args":[[{"priceCents":500,"quantity":0}]],"expectedError":"Quantity must be an integer"}]}}
```
Exactly one expected JSON result or expected exception substring is required per case. Actual
Node assertions execute the selected named export; each case records expected and observed evidence.
Other languages use their existing native test frameworks. No AI determines verdicts.

## Regression baseline

First execute the selected checks without regression; preserve the passing run ID. Rerun with
the same settings plus check "regression" and baselineId equal to that completed run's ID, from
the same runner history. The comparator checks scope/settings, recognized test-source hashes and
explicit case-plan hashes, all observed earlier verdicts and native coverage where available.
Missing coverage, changed plans or opaque aggregates are incomplete. A new actual failure fails regression.

## Local HTTP API contract tests

Use check "api" with api.url set to a reviewed literal loopback HTTP server with explicit port
and api.cases an array of explicit request/assertion definitions. For example:
```json
{"url":"http://127.0.0.1:8080/","cases":[{"name":"health","method":"GET","path":"/api/health","expectedStatus":200,"expectedJson":{"status":"ok"}}]}
```
Optional expectedText is a substring; expectedJson is exact JSON structural comparison; optional
expectedHeaders uses exact values. API tests do not follow redirects or call outside APIs.

## Isolated integration and service virtualization

Select Isolated integration tests / service virtualization (Docker) in the workbench, or
headless check "capsule" with:
```json
{"mode":"demo","postgres":false,"contract":{"mocks":[{"method":"GET","path":"/rates","status":200,"json":{"fee":3,"currency":"USD"}}],"cases":[{"name":"Owned API reads canned partner rate","method":"GET","path":"/api/rates","expect":{"status":200,"json":{"fee":3,"currency":"USD"}}}],"mockHits":[{"method":"GET","path":"/rates","count":1}]}}
```
Set this object as request.capsule. For an actual reviewed owned app use mode "image" with the
prebuilt local image tag in image, optionally postgres:true and a relative schema path. No auto
image pulls. Use the injected PUPPY_MOCK_URL in the app. The capsule checks loopback-only
isolation, tests the actual app response and mock hit counts, and removes its own temporary resources.
An unspecified endpoint never proxies to an external service. Only a separately approved one-time
live verification, if necessary, may occur outside the repeated test suite.
