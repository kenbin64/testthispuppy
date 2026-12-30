# TestThisPuppy

**Live page:** [testthispuppy.com](https://testthispuppy.com/)

**Free and open source.** TestThisPuppy original code is available under the [MIT License](LICENSE), with no license fee for personal or commercial use. Third-party tools retain their own licenses. See the [open-source testing engines and licenses](docs/OPEN-SOURCE-TOOLS.md). Optional product credit: **Testing by TestThisPuppy (https://testthispuppy.com)**.

**Independent evaluation and feedback welcome.** If you would like to evaluate the tool on previously unseen code, report a finding or suggest an improvement, contact [bingham.kenneth.w@gmail.com](mailto:bingham.kenneth.w@gmail.com?subject=TestThisPuppy%20feedback). Please include TestThisPuppy in your email subject.

**QA in a box.** Point it at a web application and its database, and one command tests the network path, the API, the forms, wrong input, SQL injection, race conditions and whole user workflows, then puts the database back exactly as it found it. Point it at code instead and it lints, runs the project's unit tests, and plants bugs to test the tests.

Most tests either mock the database, which tests the mock and not the system, or run against a shared database and leave rows behind. TestThisPuppy tests the real thing: a running application, a real PostgreSQL database and a real browser. Then it leaves no trace.

## Headless testing for local AI coding assistants

Use `ai.cmd REQUEST.json NEW-RESULT.json` on Windows or `sh ai.sh REQUEST.json NEW-RESULT.json` on Linux/macOS. Both paths must be absolute and local. This calls the same deterministic workbench checks without launching the browser or a file picker. The AI reads the structured report and recommends repairs; it never determines the test verdict. Review findings and skipped checks are not passes. A successful process exit does not establish test execution. Native runner evidence records execution and verification separately, and keeps unknown counts unknown. Empty, all-skipped, partially skipped or unverified test runs cannot certify behavior. The headless API returns exit 3 for incomplete results; observed failures remain exit 1. The legacy quick-check launcher returns nonzero for incomplete checks; Maven may map the internal exit 3 to a generic exit 1, so read its structured report for the distinction. Inspect per-row execution evidence and actual native test-case counts, not merely the number of selected checks. See the evidence contract and [separate, author-directed acceptance harness](certification/README.md). The optional ai-repair launcher previews one AI-proposed implementation edit, applies it only after explicit human approval and reruns the exact original request. See the [headless request and result contract, and AI instructions](docs/AI-HEADLESS.md).


## Expanded local workflows

- [Issue-tracker workflow](docs/ISSUE-TRACKERS.md): import reviewed ticket data, reproduce an explicit failure locally, analyze redacted logs and stack traces, export a proposed issue, and submit a reviewed exact request only after human authorization. Jira, GitHub and Azure DevOps HTTP contracts were exercised against local mock services, not live accounts.
- Native debugger: Node JavaScript, Python, Java JDI standalone mains, supported TypeScript scripts, and reviewed prebuilt .NET Debug console programs through the optional NetCoreDbg adapter. Step, inspect values, set breakpoints and review evidence. Framework-specific browser source-map and .NET test-runner debugging are not implied.
- [Version-aware native test and lint tooling](tooling/README.md): detect declared, locked and installed versions; use compatible configured project-native runners. Exact optional lint downloads are approved and cached locally, never upgraded automatically.
- [Browser style inspector](style-inspector/README.md): inspect and preview CSS in a Selenium-controlled browser, then apply only an explicitly approved source override and verify it in a fresh browser.
- The local workbench includes individual result status indicators and a puppy reaction (with optional audio); review/skip are not passing tests.

<!-- TTP_NATIVE_EVIDENCE_START -->
**Latest native self-test.** 238 of 238 native tests passed in each of three runs (219 engine, 19 demo per run; 714/714 total native executions), with 0 failed and 0 skipped. Run 2026-12-30; source commit cf7538c. Three separate compilation checks passed. TestThisPuppy reported VERIFIED for the selected unit/module checks. See the [generated evidence record](docs/verification-latest.json) and [Node Inspector recovery benchmark](docs/INSPECTOR-RECOVERY-2026-12-30.md). This is a developer-controlled self-test, not an independent third-party evaluation.
<!-- TTP_NATIVE_EVIDENCE_END -->
## Regular testing workflow for developers and AI assistants

TestThisPuppy is the primary testing solution. AI must never simulate test execution, invent results, or imply a test passed unless the actual testing suite executed it and verified the result. Any deterministic simulation or mocked dependency must be identified with its true scope; it is not proof of behavior outside that scope.

Start the local workbench with `web.cmd` or `./web.sh`. Browse to a file or folder (or paste a snippet), select individual test types or **All applicable tests**, set depth/repetitions, and press **TestThisPuppy**. Save/load a local test profile to reuse identical settings. A saved profile never authorizes execution by itself.

| Check | Actual evidence |
|---|---|
| Code, quality, Java SAST | Parser/lint and source-level diagnostics; ambiguous findings are review, not a behavioral failure. |
| Unit and module | Existing native framework/build results; explicit reviewed expected-value/exception cases for Node CommonJS exports. |
| Selenium DOM map | Read-only inventory of real forms/controls; not a passing behavioral test. |
| Selenium workflow | Actual local browser actions and explicit DOM/URL/value assertions; evidence screenshots on failure. |
| Local API contract | Real requests to the owned loopback API; expected status, JSON, headers and text against observed responses. |
| Isolated integration/service virtualization | Docker loopback-only owned app, request-matched canned third-party responses, exact mock call counts, optional disposable PostgreSQL; unknown mock routes never proxy outward. |
| Regression | Compare a prior passing run using the same profile, recognized test hashes, plans and comparable verdicts; changed or missing evidence is incomplete. |
| Mutation, composition, language modules | Use available local tools and configured test frameworks. Unavailable or unconfigured tools report skips rather than pretend to pass. |

The human supplies or approves expectations. AI may draft assertions or propose implementation changes. TestThisPuppy runs the software checks and records pass, fail, skip and review separately. Use **Copy AI directive** to put the operating procedure into AGENTS.md or CLAUDE.md. The same local request can run headlessly using `ai.cmd` / `ai.sh`. Present the actual report and exact proposed repairs; the human can approve individual fixes or all specifically listed fixes. Prefer the token-free deterministic repair queue, then AI/manual implementation edits only where necessary. Re-run the original request without weakening tests; human signs off.

Safe repairs are deliberately narrow: parser-confirmed Java syntax corrections, indentation/whitespace, and proven unused single-type imports or standalone side-effect-free locals (commented and flagged, not deleted). Orphaned functions, dynamic references and ambiguous behavior require review. Use **Take me to code**, the local editor, or the real Node runtime debugger for manual changes. Reports include source paths when known and individual/whole-report clipboard controls; the app does not send the report to a model.

Default to local, isolated tests. Mock other people's APIs rather than contacting them. One genuinely necessary live verification is outside the repeated test suite, limited to a single explicitly human-approved request. Use the Docker capsule to enforce isolation; trusted local project code can otherwise access the network. Never test production data. Dependency advisory lookups and optional AI explanation are separate opt-in online workflows, not part of a zero-network guarantee.

See [interactive workflow](docs/INTERACTIVE-WORKFLOW.md), [headless API and repair contract](docs/AI-HEADLESS.md), [test-first directives](docs/AI-TDD-DIRECTIVES.md), and [workbench scope](docs/WORKBENCH.md).

## Purpose: Human → AI → Software

AI is good at writing software. It belongs in production only where cognition or judgment is needed, not in place of ordinary repetition, because the same AI task can drift between runs. Software given the same conditions returns the same answer every time.

So TestThisPuppy checks the code people and AI write with ordinary, repeatable software:

1. **Human:** sets the goal, rules, acceptance criteria and what must not be broken; decides what still needs judgment or a manual look.
2. **AI:** can write the code, the tests and the fix list. It is never the verdict.
3. **Software:** lints the code, tests the tests, exercises the running app and its real database, and restores everything exactly.

**No AI is needed to check AI.** Every core check is deterministic software: same input and conditions, same verdict, zero AI tokens. The optional failure explainer asks Claude to explain a stack trace from redacted evidence; it is off by default, uses your own Anthropic API key, and costs tokens only when switched on.

The core verification engines are independently maintained open-source tools. [Review the exact engine, version, license and scope inventory](docs/OPEN-SOURCE-TOOLS.md). Third-party runtimes, optional services and infrastructure can have separate terms or costs.

## What it tests: every test type

| Group | Test type | What it checks, and where it runs |
|---|---|---|
| Code and libraries | **Syntax check** | Unreadable or unparseable files are reported before anything else. Desktop app; Lite for JavaScript and CSS. |
| Code and libraries | **Static analysis (lint)** | Structure, likely bugs, practices, security and style with PMD (Java), ESLint (JavaScript), Stylelint (CSS) and CSSTree (Lite CSS). Desktop app; Lite for snippets. |
| Code and libraries | **Bytecode bug scan** | SpotBugs reads compiled Java classes for likely bugs. Desktop app on Java projects. |
| Code and libraries | **Library vulnerability scan** | OSV-Scanner checks `pom.xml`, `package-lock.json`, `requirements.txt` and other dependency files for known vulnerabilities and rates each one by severity. Desktop app; needs Docker and network. |
| Exposure checks | **Reflected XSS probe** | Harmless marked HTML sent in listed query parameters and API paths must come back escaped or not at all. Desktop app (`xss.paths`) and quick check (`--xss /path?q=`); site plans generate targets for search forms. |
| Exposure checks | **Error-page exposure** | Error responses are probed for leaked stack traces from Java, Spring, Python and Node.js. Desktop full run (`errors.check`) and quick site check. |
| Tests and test quality | **Project unit tests** | Runs the project's own tests: Maven reports every test by name; npm projects run their test script. Quick check on a trusted project folder. |
| Tests and test quality | **Mutation testing** | PIT plants small bugs in Java code one at a time and reruns the tests. A surviving bug is a gap in the tests. Minimum score defaults to 80 percent. Desktop app and quick check on Maven projects with the pitest plugin. |
| Network and database | **Connection check** | Resolves the database host, reaches its port, logs in and runs `SELECT 1`, then traces the network route as information. Desktop full run before anything touches the database. |
| Network and database | **Database guard** | Refuses unapproved databases and any address containing "prod" for external databases. Desktop full run in external mode. |
| Network and database | **Snapshot, seed and exact restore** | Records every row and sequence, seeds believable Latin dummy rows parents first, restores in one transaction, then verifies a second snapshot matches the first exactly. Desktop full run; internal mode creates and deletes a throwaway PostgreSQL in Docker. |
| HTTP and browser | **HTTP table tests** | Sends each request and checks status and expected text (GET, POST, PUT, DELETE and others). Desktop full run; Lite HTTP tab where the server allows browser CORS. |
| HTTP and browser | **Happy-path form test** | Fills every form field with believable dummy data, submits, and expects the saved page text. Desktop full run in a real browser (Selenium). |
| HTTP and browser | **Wrong-input test** | Gives each field a wrong value with the browser's own checks bypassed; the server must refuse cleanly: not save and not return 500. Desktop full run. |
| HTTP and browser | **SQL injection test** | Classic attack strings through every text field and API path or body; tables and rows stay intact and any saved text is stored literally. Desktop full run in the internal throwaway database only; refused elsewhere. |
| HTTP and browser | **Race-condition test** | Releases many identical create requests at once; every request succeeds and the table grows by exactly that many rows. Desktop full run (`race.*` settings). |
| HTTP and browser | **Workflow and macro tests** | Multi-step tables or clicks recorded by `MacroRecorder`, repeated with fresh dummy data, with optional database row expectations. Desktop full run (`macros` folder and `macro.repeat`); demo frames are recorded when enabled. |
| Sites, desktop and analysis | **Site check (read-only)** | Page answer and timing, real-browser console errors, same-site broken links, stylesheet loading, own CSS lint with Stylelint, error-page stack traces, and missing security headers listed as advice. Quick check on a site URL; never submits forms. |
| Sites, desktop and analysis | **Site map and test plan** | Crawls pages and forms read-only and writes a plan with HTTP cases, page tests, macros and XSS probes for a copy of the site; the live-site guard refuses the original. Quick check with `--plan --copy <url>`. |
| Sites, desktop and analysis | **Windows desktop scenario** | Launches a reviewed local app with `--trust`, uses UI Automation to click, double-click, invoke, drag, press keys and set values, and verifies windows, text and process state; isolates app data by default and cleans up. Desktop runner via `check.cmd desktop`. |
| Sites, desktop and analysis | **Log analysis** | Reduces the app log to distinct root causes with secrets hidden and writes `puppy-analysis.md`. Desktop full run. |
| Sites, desktop and analysis | **Optional AI failure explanation** | Off by default. With your own Anthropic key, Claude explains failures from redacted evidence and is charged by tokens only when enabled. Desktop full run; never the pass or fail verdict. |

## Test first, in natural language

Test-first programming does not need an AI coding assistant. Write the expected HTTP calls, page checks or browser workflow as plain table rows before the feature exists, run the check and watch it fail (red), build until it passes (green), and keep the table as the regression test. The tables are ordinary natural-language programming that deterministic software executes: no model writes the test and no model decides the verdict.

```
name                   | method | path                         | body | expectedStatus | expectedText
read a seeded customer | GET    | /api/customers/{customer.id} |      | 200            | {customer.name}
create a customer      | POST   | /api/customers               | {"name": "Lorem", "email": "l@e.test"} | 201 | Lorem
```

```
name                   | path           | expectedText
fill the customer form | /customers/new | Saved customer
```

```
action      | target         | value
open        | /customers/new |
type        | name=email     | {dummy:email}
submit      |                |
expect-text |                | Saved customer
```

**Reports are data, not one collapsed number.** Every test or step keeps its own row in the JSON report and the HTML report, with its kind, name, outcome, duration and detail. A failed row names the line or field.

**The database is real, never a mock.** Internal mode creates a throwaway PostgreSQL in Docker, creates the real schema, seeds real rows, runs every check against them and deletes the container at the end. In external mode the database is snapshotted first, restored in one transaction and checked against a second snapshot; one test cannot leak state into the next.

## Two database modes

| | External | Internal |
|---|---|---|
| Database | Yours, with credentials | Throwaway, created by the run in Docker |
| App | Already running | Started by the run (`app.command`) |
| After the run | Restored to its exact snapshot | Restored, verified, then deleted entirely |
| SQL injection tests | Refused and reported as skipped | Allowed |

- **External mode** (`db.mode=external`, the default) connects to an existing test database. It must be on the approved list (`db.allowed`), and any address containing "prod" is refused.
- **Internal mode** (`db.mode=internal`) creates a brand-new PostgreSQL with Testcontainers, applies your schema file (`db.schema`), starts the app against it and deletes everything afterwards.
- **Code-only mode** (`db.mode=none`) runs the code checks and mutation testing with no app and no database; see `puppy/puppy-code.properties`.

## Install

You need:

- **Java 21** and **Maven**
- **Docker** (for throwaway PostgreSQL databases and OSV-Scanner)
- **Google Chrome** (Selenium finds and downloads the matching ChromeDriver itself)
- **Node.js** (optional; ESLint and Stylelint are installed once into `~/.testthispuppy` when JavaScript or CSS checks run)
- **Windows, .NET 10 SDK and an interactive desktop session** (only for native Windows desktop scenarios)

```
git clone https://github.com/kenbin64/testthispuppy.git
cd testthispuppy
mvn -q install
```

On Windows, if Maven reports a certificate error (common behind antivirus that inspects secure traffic):

```
set MAVEN_OPTS=-Djavax.net.ssl.trustStoreType=Windows-ROOT
```

## Quick check: no settings file

Point it at something and it works out what to do:

```
check.cmd -                                   code piped in, e.g.  type Snippet.java | check.cmd -
check.cmd Game.java                           one source file
check.cmd C:\code\my-app                      a project folder
check.cmd https://github.com/owner/repo       a Git repository
check.cmd https://my-site.example             a running site or web app
check.cmd https://my-site.example --plan --copy http://localhost:8080   turn a site into a test plan
check.cmd desktop scenario.json --trust      a Windows desktop scenario (launches the named app)
```

On Mac and Linux use `./check.sh` instead of `check.cmd`.

| Target | What it checks |
|---|---|
| A snippet or one file | Syntax first, then bugs and practices. A Java fragment is wrapped so it parses without moving line numbers. |
| A project folder | Code check and libraries; the project's own unit tests (Maven: every test by name; npm: the test script); test the tests (Maven projects with the pitest plugin). |
| A Git repository | Copied to a temporary folder, read, then deleted: code and libraries. Tests are not run and the project is not built unless you add `--trust`. |
| A site | Real-browser read-only check: answer and timing, console errors, same-site broken links, stylesheet failures, CSS lint (`css-fixes.md`), error-page stack traces, and security headers as advice. No forms are submitted. |
| A Windows desktop scenario | Launches only the executable in the reviewed scenario and checks it through Windows UI Automation. Requires `--trust`. |

Use `site:`, `repo:` or `code:` to say which kind of address you mean when it is ambiguous. Options: `--level quick|standard|thorough`, `--checks`, `--language`, `--globals`, `--skip`, `--trust`, `--no-tests`, `--no-mutation`, `--xss /path?q=` (sites), `--settle` (milliseconds for site scripts, default 3000), `--out` (report folder, default `puppy-check`).

## Interactive test and fix loop

Launch `web.cmd` or `./web.sh` to choose local source, select checks and repetitions, review results, request guarded fixes, and rerun. See [Interactive workflow](docs/INTERACTIVE-WORKFLOW.md).

## Deterministic testing workbench

Use source-quality preview and guarded fixes, run API contracts and canned mocks in a loopback-only Docker capsule, or inspect and retain diagnostic evidence in a separate workbench. See [Deterministic testing workbench](docs/WORKBENCH.md).

## Programming modules

Run `check.cmd module <language> <local-project> --trust` (or `./check.sh`). The initial modules are Java/Maven, .NET/C#, Python, Node.js, and TypeScript. Each uses the project's local toolchain and writes the normal TestThisPuppy reports. See [Programming modules](docs/MODULES.md) for commands and prerequisites.

## Full run

Internal mode (no database or app needs to be running):

```
cd puppy
mvn -q exec:java -Dexec.args=puppy-internal.properties
```

External mode, with the demo app and its database already running on port 8080:

```
docker compose up -d
java -jar demo-app/target/demo-app-1.0.0.jar
cd puppy
mvn -q exec:java
```

Code-only mode:

```
cd puppy
mvn -q exec:java -Dexec.args=puppy-code.properties
```

Every run follows the same order: guard, connection check, snapshot, seed, HTTP tests, race test, browser checks (happy path, wrong input, SQL injection), macros, restore, verify, optional code check, optional mutation testing, log analysis, report. Cleanup runs in a `finally` block even when a step throws. The process exits 0 when everything passed, 1 when a test failed, and 2 if the run itself crashed.

## In your browser: local web app or TestThisPuppy Lite

**Local web app:** run `web.cmd` (Windows) or `./web.sh` (Mac and Linux). A page opens: paste code, or pick a project folder, a Git address or a website; press **Run the check**; watch the log live; read pass and fail counts, failures and issues worth a look, with links to the full report and the fix list. Past checks are listed below.

Everything runs on your computer and nothing is uploaded. The server answers only this computer, and every request needs the secret token in the address it opened. Add `--phone` to also use it from a phone or tablet on the same Wi-Fi: the window shows an address and a 6-digit PIN (five wrong PINs lock phone sign-in until restart). Build once first with `mvn -q install -DskipTests`.

**TestThisPuppy Lite** is the part that fits in a web page: ESLint and CSSTree lint for JavaScript and CSS snippets, plus HTTP checks, all in the browser with nothing uploaded and no install. The live page at [testthispuppy.com](https://testthispuppy.com/) runs the testing lint above the fold. The full browser version is at [appl.butterflyfx.app/testthispuppy](https://appl.butterflyfx.app/testthispuppy/). A web page can only read HTTP answers from servers that send `Access-Control-Allow-Origin`; the desktop app has no such limit.

## Hosted dashboard with a local runner

The hosted mode separates the dashboard from the machine that runs the checks. The dashboard can be hosted behind HTTPS; a runner on your computer connects outbound, receives jobs, and runs `QuickCheck` locally. Project folders stay on the runner, and database and network connections are made from the runner computer.

Job details, live logs and reports are encrypted with AES-GCM in the dashboard and runner. The relay API stores only encrypted payloads plus job IDs, status and timestamps; it never receives the shared job key. This is a single-owner prototype with one runner token, not a multi-account hosted service. The dashboard HTML is served by the relay, so host it only where you trust the operator. The relay persists its encrypted queue and history under `/data` in the included Docker setup.

Build the project first with `mvn -q install -DskipTests`. Generate three independent secrets (run this command once per secret):

```
mvn -q -f puppy/pom.xml exec:java -Dexec.args="hosted-secret"
```

Use one as `TESTTHISPUPPY_HOSTED_ADMIN_TOKEN`, one as `TESTTHISPUPPY_HOSTED_RUNNER_TOKEN`, and one as `TESTTHISPUPPY_HOSTED_JOB_KEY`. Set the admin and runner tokens on the hosted service. Set the matching runner token and job key on the local runner. Enter the admin token and job key in the dashboard tab.

For a local development start on Windows, set the admin and runner token environment variables and run `hosted.cmd` (`hosted.sh` on Mac and Linux). For a Docker host, configure the environment variables and run:

```
docker compose -f compose.hosted.yml up --build -d
```

The container binds to `127.0.0.1:8080`; put it behind a TLS reverse proxy before connecting from the public internet. Then start the local runner from this repository:

```
TESTTHISPUPPY_HOSTED_URL=https://your-domain.example
TESTTHISPUPPY_HOSTED_RUNNER_TOKEN=<matching-runner-token>
TESTTHISPUPPY_HOSTED_JOB_KEY=<matching-job-key>
./runner.sh
```

On Windows, set the same variables in PowerShell and run `runner.cmd`. The runner stores full reports locally in `~/.testthispuppy/hosted-runs`; the dashboard receives only the encrypted report and shows it after decrypting it in your browser tab. A relay restart marks any active check as interrupted rather than silently rerunning it.

## Native Windows desktop checks

TestThisPuppy includes a Windows UI Automation runner for native desktop applications. Review a scenario file, then run it with the explicit `--trust` flag because it launches the named program:

```powershell
C:\projects\testthispuppy\check.cmd desktop C:\path\to\desktop-scenario.json --trust --out C:\path\to\qa-report
```

For native toolkits that expose unnamed UI Automation panes, a `clickAt` step takes fractional
`x` and `y` coordinates between 0 and 1, measured from the target window’s top-left corner.
The runner checks that the target window owns the point before clicking.

The runner requires Windows, .NET 10 SDK, an interactive desktop session, and a built TestThisPuppy Maven module. It can locate controls by UI Automation name, automation ID, and control type, and exercise click, double-click, invoke, dragDrop, pressKey, and set-value actions. It also verifies windows, text, and process state, and can wait for controls. Temporary app data is isolated by default and removed after a passing run; on failure it can be kept for diagnosis. It closes only the process it started. See [docs/DESKTOP.md](docs/DESKTOP.md) for the scenario format and boundaries: UI Automation checks do not assert pixels, audio quality, external hardware, or every Windows configuration.

## What it found on its first run

Against the demo app in this repository, the wrong-input checks found four real bugs that the browser's own checks had been hiding. The server saved a customer with an empty name, saved "not-an-email" as an email address, crashed with a server error on an order for a customer that does not exist, and saved an order with an empty product. The fixes are in the demo app, and four regression tests now pin them. Those tests were run against the original code to prove they catch the bugs: they failed there, and they pass now.

## A real run and the tests behind the tester

Internal mode, each macro repeated 50 times: **143 passed, 0 failed**, including:

```
  PASS  network  ping the database                     14 ms  logged in and SELECT 1 answered; PostgreSQL 16.16
  PASS  race     25 POST /api/customers at once       132 ms  25 of 25 succeeded; customer grew by 25 (exact)
  PASS  wrong    fill the order form: customerId set to an option that does not exist   907 ms  refused cleanly: New order
  PASS  injection fill the customer form: name = x'); DROP TABLE customer; --   757 ms  stored safely as plain text; tables intact
  PASS  macro    customer-then-order #50             3493 ms  14 steps passed
  PASS  cleanup  restore the database                  31 ms  deleted 27, set back 0, put back 0, reset 2 sequences; database matches the snapshot exactly
  PASS  cleanup  delete the throwaway database          0 ms  container stopped and removed
```

The native suite covers these classes of checks. The current totals are generated from the latest native self-test above:

- **Tester unit, controller and regression tests:** `DummyValuesTest`, `HttpTesterTest`, `PageScannerTest`, `PlumbingTest`, `ReporterTest`, `LogAnalyzerTest`, `MacroRecorderTest`, `MutationCheckTest`, `ExposureChecksTest`, `SitePlanTest`, `QuickCheckTest`, `CodeCheckTest`, `WebAppTest`, `WrongValuesTest`, `ConnectionCheckTest`, `FrameRecorderTest`, and `SiteCheckTest`. `SiteCheckTest` drives real headless Chrome against local pages to check console errors, broken links, CSS lint and error-page advice.
- **Failure paths:** `FailurePathsTest` forces every error branch on purpose: a seed that cannot succeed, an unreachable database, a restore blocked partway through (it rolls back completely), an app that dies at start, a page without a submit button, a missing test file.
- **Real database checks:** `FailurePathsTest` and `InternalDatabaseChecksTest` start a throwaway PostgreSQL in Docker and run with no database mocks. The real-database fixture tests require Docker; other tests use the native project runner without the database container.
- **Hosted mode:** `HostedRelayTest` covers tokens, job lifecycle, malformed input, restart persistence and queue trimming; `HostedRunnerTest` covers secret generation, URL normalization, AES-GCM round trips and tamper rejection.
- **Desktop:** `DesktopCheckTest` covers the `--trust` refusal, missing scenario handling and platform guards on Windows.

`.github/workflows/ci.yml` runs `mvn -B install` and a full internal-mode run on every push and pull request, and keeps the report, analysis, app log and failure screenshots as artifacts.

## Benchmarks and recorded results

- **First run on the demo app:** 4 real bugs found by wrong-input checks, hidden from the browser's own validation.
- **Recorded internal-mode run:** 143 of 143 checks passed, each workflow repeated 50 times, including 25 requests fired at once (exactly 25 rows appeared) and 15 SQL injection attacks (every table intact). The database matched its starting snapshot exactly, including id sequences.
- **Bug-zoo benchmark:** 21 defects planted on purpose in a small Spring Boot app (9 behaviour, 9 code, 2 weak tests, 1 vulnerable library). In v2, TestThisPuppy found **18 of 21 with a written spec** and **15 of 21 automatically**, against **12 of 21 for all the other tools together** (SonarQube Community, SpotBugs + FindSecBugs, OWASP ZAP and OSV-Scanner). The project author created the fixture, answer key and tool. The v2 fixes were designed from the first pass's misses, so this is an author-controlled regression benchmark, not an independent comparison or evidence of performance on unseen code. Method, answer key and raw output are in [benchmark/RESULTS.md](benchmark/RESULTS.md), [benchmark/METHOD.md](benchmark/METHOD.md) and [benchmark/COMPARISON.md](benchmark/COMPARISON.md).
- **Mutation testing the demo app:** before the tests were strengthened, they ran 99 percent of the lines but caught only 31 of 41 planted bugs; after the fix, the recorded internal and code runs caught 53 of 53 planted bugs.
- **Three Pillars gate:** a separate companion project caught 41 of 41 planted bugs on a real Java project in about fourteen seconds for zero AI tokens, where one AI-review pass spent about 1,500 tokens. See [kwbingham.com/work/three-pillars](https://kwbingham.com/work/three-pillars).

## Watch it, or run the demo

- **Open the live page:** [testthispuppy.com](https://testthispuppy.com/)
- **Watch a recorded real run, step by step:** [kwbingham.com/work/testthispuppy-demo](https://kwbingham.com/work/testthispuppy-demo)
- **Case study:** [kwbingham.com/work/testthispuppy](https://kwbingham.com/work/testthispuppy)
- **Run the demo yourself:** with Java 21, Maven, Docker and Chrome installed, run `demo.cmd` (Windows) or `./demo.sh` (Mac and Linux) from this folder. It checks what it needs, builds everything, runs every check on a throwaway database with Chrome visible so you can watch, and opens an HTML report at the end. Each browser step is also saved as a captioned frame in `puppy/demo-frames`.

## Documentation

- [User guide](docs/GUIDE.md): modes, every setting, writing tests, the checks, reading the report, CI and troubleshooting
- [Macros](docs/MACROS.md): workflow steps, recording by clicking through the app, and running hundreds of variations
- [Architecture](docs/ARCHITECTURE.md): the classes, why it snapshots instead of rolling back, the safety rules, and the tests behind it
- [Windows desktop checks](docs/DESKTOP.md): scenario format, supported UI Automation actions, app-data isolation and limits
- [Benchmark results](benchmark/RESULTS.md), [method](benchmark/METHOD.md) and [feature comparison](benchmark/COMPARISON.md)

## Layout

```
demo-app/       a small Spring Boot app (customers and orders, REST and HTML forms, embedded Tomcat) to test against
puppy/          the tester, one class per job, with its settings, test tables and macros
desktop-runner/ the Windows UI Automation runner used by native desktop scenarios
benchmark/      the 21-defect bug zoo, answer key and comparison results
puppy-check/    default folder for quick-check reports (report.html, report.json, code-fixes.md)
docs/           the guides
.github/        the CI workflow that runs everything on every push
Dockerfile.hosted, compose.hosted.yml, hosted.*, runner.*   hosted dashboard and local runner
```

## Privacy

The default desktop and VS Code workflows keep source, test data and reports on your computer. The browser lint demo runs locally in the browser; selected network tests contact their authorized targets directly. This site is hosted on Cloudflare, with Cloudflare-provided usage/performance statistics and no separate TestThisPuppy tracking system. Optional hosted and AI features have separate data flows. Read the [full privacy notice](docs/PRIVACY.md).

## Testing scope and responsible use

TestThisPuppy brings established open-source testing tools together under one umbrella. I have tested selected integrations and their interoperability with TestThisPuppy, not independently verified or certified every upstream testing engine. Please consult each project's own testing documentation, methodology and license.

Test results are evidence to be evaluated with human judgment, not a guarantee of correctness or safety. Review test configurations, validate results in an isolated environment, and only run tests against code and systems you are authorized to test. Never use production data for destructive testing.

TestThisPuppy and this site are provided as-is, without warranty. To the extent permitted by applicable law, the author disclaims liability for losses arising from use of the software, site, or reliance on its results. See the [MIT License](LICENSE) for the applicable software terms and the [upstream sources and licenses](docs/OPEN-SOURCE-TOOLS.md).

## Known limits

- It reads the `public` schema of PostgreSQL. Other databases need their own schema queries and sequence handling.
- Every table needs a primary key, so rows can be told apart.
- If a test points an existing row at a brand-new parent and also deletes an original parent, the restore order can hit a foreign key. The restore then rolls back and reports the failure instead of leaving a half-restored database.
- The form filler picks the first real option in each dropdown and ticks every checkbox. Pages that need specific values are better covered by a macro.
- The browser Lite version is a subset: it checks code snippets and HTTP answers the browser is allowed to read, not Java projects, unit tests, mutation testing, databases or CORS-blocked servers.
- Software checks what it is told to check. Passing tests and a high mutation score mean the tests are strong and the code passes them, not that the specification is right. Real-world performance, novel security and whether a product is good need human judgment.
- Desktop checks launch local programs and interact with the user's visible desktop, so `--trust` is mandatory. They do not assert pixels, audio quality, external hardware, or every Windows configuration.
- The optional AI analysis is built and its prompt is tested, but it needs your own Anthropic API credentials, each analysis is a paid call, and it is off by default.

## Credit

**Concept and direction: Kenneth W. Bingham.**

I am a software engineering veteran with 15 years of experience, including hands-on work with multiple testing suites. I started this project about 10 years ago, and AI assistants have helped me develop it into the comprehensive testing suite it is today.

TestThisPuppy executes its core testing functions deterministically, without consuming AI tokens. Tokens are used only when an AI assistant is directly involved, such as interpreting results, proposing tests, or assisting with repairs. The testing engines themselves can operate entirely without AI.


## Latest verification

See the [latest generated evidence record](docs/verification-latest.json). Earlier records from [December 20](docs/VERIFICATION-2026-12-20.md) and [December 26](docs/VERIFICATION-2026-12-26.md) are retained as historical, differently scoped checks; do not add their counts to the latest run.

**Actual product interoperability (December 29, 2026).** 52/52 functional result rows passed; PIT killed 53/53 generated mutants in the demo fixture; 5/5 browser/API contracts matched; 37/41 certification contracts matched (4 explicitly unverified, 0 mismatches), and 7/7 additional native runner contracts matched. See [the actual execution method, logs, timings, native reports and machine-readable evidence](docs/PRODUCT-INTEROPERABILITY-2026-12-29.md). Expected failures and incomplete results are included; this is not independent certification or a universal coverage guarantee.

**Terms and responsible use.** Read the [Terms of Service and Responsible Use](https://github.com/kenbin64/testthispuppy/blob/main/docs/TERMS-OF-SERVICE.md). Read and agree to the terms before using the official distributed software. The official website download flow asks for affirmative acknowledgment; no TestThisPuppy.com account or server-side acceptance record is required for default local use. The MIT License and upstream licenses remain unchanged.

**License scope and bug reports.** MIT covers only the original TestThisPuppy integration; it does not claim ownership of or change any upstream vendor license. See the [individual open-source tool licenses](https://github.com/kenbin64/testthispuppy/blob/main/docs/OPEN-SOURCE-TOOLS.md). Report reproducible bugs or version incompatibilities at [bingham.kenneth.w@gmail.com](mailto:bingham.kenneth.w@gmail.com?subject=TestThisPuppy%20Bug%20Report) with TestThisPuppy in the subject. Include the affected tool/version, reproduction, actual/expected outcome and sanitized evidence. [Actual browser Lite audit verification](https://github.com/kenbin64/testthispuppy/blob/main/docs/LITE-INTEROPERABILITY-2026-12-29.md).

**AI data boundary.** The default deterministic local runner does not send your source, test data or reports to AI vendors. An AI assistant only receives information if you independently authorize its access, share data with it, or explicitly configure an optional AI integration; reviewed native code and optional tools may separately use networks. See [privacy notice](https://github.com/kenbin64/testthispuppy/blob/main/docs/PRIVACY.md).

**Individual vendor policies.** TestThisPuppy integrates established tools but does not speak for or independently certify upstream vendors' privacy policies, terms or security practices. Consult the respective vendors directly and follow your organization's approved tooling policy. See the [privacy notice](https://github.com/kenbin64/testthispuppy/blob/main/docs/PRIVACY.md) and [upstream source inventory](https://github.com/kenbin64/testthispuppy/blob/main/docs/OPEN-SOURCE-TOOLS.md).
