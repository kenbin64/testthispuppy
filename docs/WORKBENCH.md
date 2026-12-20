# Deterministic testing workbench

Use TestThisPuppy on hand-written code and AI-produced code the same way. Developers or AI can propose tests, read reports and make changes. The formatter, static analyzers, test runners and explicit assertions produce the results. The workbench does not make AI calls, modify application behavior, grade its own work, or certify that an application is correct or secure.

## Local paste-and-lint

Open the separate [local snippet lint form](LOCAL-LINT.md) for version-aware parsing and format preview. It runs installed tools on your own computer, not in the evidence container or on Cloudflare.

## Source quality and fixes

From PowerShell, after building TestThisPuppy:

```powershell
.\check.cmd quality C:\projects\my-app --out C:\projects\qa-report
.\check.cmd quality C:\projects\my-app --apply --out C:\projects\qa-report
```

Preview is the default. See `source-quality.md` for file/line findings and proposed edits. Java gets PMD findings for syntax, complexity and maintainability, selected exception handling, unused elements and redundant patterns. Java, C#, Python, JavaScript, TypeScript, HTML and CSS receive supported line-style checks. This is not a completeness claim for static analysis across every language. Use [Programming modules](MODULES.md) for compiler, syntax and project tests, including C#, Python, Node.js, and TypeScript. Existing dependency scans and language lint are separate QuickCheck features.

The interactive and headless guarded repair queue also supports parser-confirmed Java semicolon insertion, limited indentation/whitespace, and commenting (not deleting) proven unused single-type imports and safe standalone local declarations. It never guesses missing tokens, rewrites logic, deletes orphaned functions, or changes test expectations. Preview exact edits and obtain the human's approval before applying. The older command-line quality preview/apply path remains limited to its own verified edits. Review rule findings and use an appropriate language formatter, compiler, or developer-approved fix. Form validation and runtime behavior are verified by explicit assertions, not inferred from source appearance.

## Test-first workflow

Use the [optional AI instructions and red/green evidence recorder](AI-TDD-DIRECTIVES.md) for red, green and refactor.

## Turn Python source into reviewable unit tests

```powershell
.\check.cmd plan-tests C:\projects\my-app\logic.py --out C:\projects\qa-plan
.\check.cmd generate-tests C:\projects\qa-plan\source-test-draft.json --out C:\projects\qa-plan
```

The Python standard-library AST reader looks at supported function signatures and boundaries without importing the target module. It drafts normal, edge, wrong-input, and potential exception cases for each supported function. These are hypotheses, not test verdicts. Review the proposed inputs against the requirements, supply `expected: {"returns": VALUE}` or `expected: {"raises": "ValueError"}`, and set `approved: true` only for the rows you want. The generator writes Python `unittest` code only for rows with an approved expectation; it does not run that code. After review, run the generated unittest after review or place it in the target project's test suite and run the trusted Python module. The generated test refers to the original local source path; regenerate it if that path changes. Automatic source-to-test drafting currently supports Python only. Existing Java, C#, Node.js and TypeScript suites can still be run with their respective modules.

## Isolated API and form checks in Docker

Use Docker in Linux-container mode. These commands use existing local images and do not automatically pull them:

```powershell
.\sandbox.cmd --demo --spec sandbox/demo.json --postgres --schema sandbox/demo.sql
.\sandbox.cmd --app-image my-reviewed-app:local --trust-image --postgres --spec my-contract.json
```

The capsule uses cached `python:3-slim` and optionally `postgres:16`. Pre-pull those official images separately if needed. Build your own reviewed app image beforehand; its default command should start HTTP on `PUPPY_HTTP_PORT` (18080). Use `PUPPY_MOCK_URL` for dependencies and configure the app to use the disposable `DATABASE_URL` when PostgreSQL is enabled. The optional schema file is executed only in that database. The built-in demo verifies form responses and dependency stubbing; it initializes the optional database fixture separately and is not an example of database-backed form persistence.

An unnetworked runner starts with Docker's `none` driver. The owned app and disposable PostgreSQL join that same loopback-only network namespace. There are no published capsule ports, host directories, host credentials or routes, Docker socket mounts, real third-party API calls, existing databases or automatic redirect following. The app must come from an explicitly trusted locally built image; network isolation is not a guarantee against a malicious image or engine. Ordinary language-module runs and legacy website commands are not this sandbox.

A contract uses named requests with a method, relative path, optional body, and expected response status, JSON, body text or headers. Fixtures can return canned responses and assert call counts. An unconfigured mock returns 404 and never proxies. Reports include the observed status and assertion outcomes; raw response bodies are not retained. See `sandbox/demo.json` at the project root for the exact format. Reports default to `puppy-capsule-report`. Containers and the database's ephemeral storage are removed after the run; report files are outside the capsule.

## Evidence workbench in Docker

Build the local image, then bind it to this computer only. The Java runtime base is `eclipse-temurin:21-jre`; Docker may need to fetch it for the image build. Maven resolves Java dependencies before Docker stages the compiled workbench.

```powershell
python sandbox/build_workbench.py
docker volume create testthispuppy-evidence
docker run --rm -p 127.0.0.1:7780:7780 --mount type=volume,src=testthispuppy-evidence,dst=/data testthispuppy-workbench:local
```

Open http://127.0.0.1:7780/. Paste Java, Python, Node.js, or basic .NET stack traces and ERROR lines for grouped, redacted findings. Saving is optional. Paste a TestThisPuppy JSON report into the import form to save validated pass/fail/skip totals, or export the saved summaries as JSON. Raw pasted text and report rows are not stored in H2. The separate named volume retains saved evidence across workbench restarts and is never mounted into a test capsule. Existing optional AI explanation elsewhere in TestThisPuppy stays opt-in. If running without Docker, use `.\check.cmd evidence`; it defaults to a local H2 file under the current user's home directory.

You can also run source-quality preview inside the workbench image with `--network none`, a read-only bind for `/src`, and a separate writable bind for `/out`: pass `check quality /src --out /out` after the image name. The workbench image does not bundle the .NET, Python, Node.js or TypeScript project toolchains. Those existing language modules use the installed tools described in [Programming modules](MODULES.md).


## Current local workbench

Select individual checks or all applicable checks. Saved profiles, manual Node expected-value/exception cases, Selenium DOM mapping and actual browser workflows, local API contracts, service virtualization in the isolated Docker capsule, regression baseline comparisons, source navigation and real Node breakpoints are available in the interactive workbench. See [Interactive workflow](INTERACTIVE-WORKFLOW.md) and [headless contract](AI-HEADLESS.md). Third-party APIs use canned fixtures and exact mock hit counts, not repeated real calls. The human must approve each proposed repair or all explicitly listed repairs; prefer deterministic fixes before AI implementation edits.
