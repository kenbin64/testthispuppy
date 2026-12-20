# The interactive TestThisPuppy workflow

Start the local app from the checkout with `web.cmd` (Windows) or `./web.sh` (Mac/Linux). If the application has not been built yet, run `mvn -q install -DskipTests` first.

1. Choose a codebase folder, a source file, or paste a snippet. Browse this computer opens the native desktop picker; cancel leaves the current path unchanged. Select the checks appropriate for that target. Use the project's own tests only for code you have reviewed and trust; those tests execute code as your local user.
2. Choose how many times to repeat the selected checks. Repetition can reveal inconsistent outcomes; it does not magically create more distinct tests or increase coverage.
3. Choose automatic expectations (the tools' existing rules and assertions) or enter an expectation. The deterministic count language accepts `all pass` or predicates such as `failed=0, skipped=0`. These compare actual result rows before adding the expectation row. A statement such as "the cart returns 15" needs a real behavioral assertion in a test. It is retained for review, not silently interpreted or marked passed.
4. Press **TestThisPuppy**. Live test events and the report indicate what ran, what failed and what was skipped. A successful assertion is not proof of complete coverage. A skipped or unavailable check must not count as success.
5. Review the result item and its source location when a tool identified one. **Fix it** is reserved for an explicitly offered, guarded source correction; it is not a general code-writing service. **I will fix** leaves the developer in control of edits, including optional help from any AI. Rerun after correcting the code with the same selected tests and expectations.
6. Continue the cycle until the selected tests pass, then review the outcome and give human sign-off. The happy puppy reacts to check starts and success; the sad puppy reacts to failures. Its animation is a visualization of evidence, not an independent test.

## Review and apply safe repairs

Select individual repairable findings or select all, then use **Fix all** (or **Fix selected**). With **Get approval before making each change** turned on, review the exact before/after line and approve or skip each proposal. The app applies only your approved selections after review, then reruns the same tests. A stale source file is skipped rather than overwritten.

Current verified Java repairs cover tabs/trailing whitespace, matching closing-brace indentation, a redundant top-level semicolon, a single parser-confirmed missing semicolon, and explicitly unused single-type imports or safe standalone local declarations. Unused items are commented and flagged, not deleted. Ambiguous or potentially side-effectful declarations and orphaned functions require review; the program does not guess missing tokens or rewrite application logic.

## Built-in editor and breakpoints

Use **Take me to code** at a finding with a verified source location, or open a selected source file directly. The local editor shows line numbers and requires an explicit Save. Existing files are not overwritten if they changed outside this editor since opening. For a real Node.js runtime breakpoint, save first, click a line number or enter it, choose the script or built-in Node test mode, trust the reviewed source and press **Start debugger**. The runtime pauses and reports the actual line and local variables. Continue, step over, step into or stop. Debugging is local, no model is used, and the debugger is not yet implemented for Java, Python or .NET runtimes.

## Copy evidence for your AI assistant

Click the clipboard icon beside a failure or finding to copy an individual diagnostic prompt. We recommend sharing and resolving one incident at a time. Paste the prompt into your chosen AI yourself; the app does not contact the AI. **Copy entire report** copies the result rows, totals, available context, and instructions to correct the code without weakening the tests. Copying does not send anything to AI. Review the copied text for personal information or secrets before pasting it into your chosen assistant.

## Try the bundled example

Click **Example test** for the deliberately buggy sample cart app, or **Passing example** for the copy with the correction. The app selects the local project folder, Node.js, Language module, and Project tests. Confirm trust for the reviewed sample, then run it. See [the sample walkthrough](../examples/puppy-sample/README.md) to fix the exact same failing code yourself.

Double-click a folder in the desktop folder picker to drill down, or highlight it and click **Open folder**. The **Use this folder** button commits only the folder currently displayed.

## Supported local checks

The primary app offers Java, JavaScript and CSS snippet code checks, source-quality findings, and the selected local project build/test adapters. Version-aware paste-and-lint for the other supported languages and markup formats remains available via `lint.cmd` (Windows); it does not execute pasted programs. Online dependency advisory scanning is separate from this browser workflow. Selecting it here produces an explicit skip, not a pass. Mutation testing requires a reviewed Maven project with PIT already configured.

## What this does not do

The tool does not infer every business requirement, guarantee defect-free code, or give AI authority to grade its own work. Project commands may execute trusted local code. Use the separate isolated Docker test capsule for compatible disposable HTTP/database integration scenarios; never run tests against production data by default.

See [Programming modules](MODULES.md), [Local snippet lint](LOCAL-LINT.md), and [Deterministic workbench](WORKBENCH.md) for the available local engines and their exact scope.


## Privacy

The public browser-only lint demo keeps pasted source in the browser. The local workbench sends source only to the local test runner on this computer; TestThisPuppy does not upload source, test data, or result reports or send them to AI. Reviewed project code and toolchains may themselves make network requests, so run only code you trust. Clipboard prompts are copied locally and you decide whether to share them.

## AI assistants with local access

Use the noninteractive [headless command interface](AI-HEADLESS.md). It invokes the same software checks and returns structured local evidence without launching a browser or dialog.

## Reusable test profiles

Save test profile exports the selected local source, checks, depth, repetitions, explicit expectations, and optional Selenium URL/step table as a headless-compatible JSON request. Load test profile validates and restores these settings without running anything. Execution trust is always false in exported/imported profiles; a human must review the target and authorize execution each time. The file and any pasted code stay local.


## Choose individual test types

Select individual checks or All applicable tests. Unit tests can run the project native framework or, for Node CommonJS, the named export with manually entered expected JSON or expected exception cases. The Copy AI unit prompt drafts candidates without sending source to AI. DOM mapping inventories actual form controls; Selenium workflow steps operate the real local browser and assert values, text, visibility or URL. Local API contracts compare exact JSON, status and expected headers/text. The Docker service-virtualization option runs a trusted prebuilt app or demo with canned third-party responses, verifies mock hit counts and optionally uses disposable PostgreSQL. No external requests are forwarded by the mock. Regression compares the same test profile and recognized test sources against a prior passing run; missing or changed evidence is incomplete. See [headless contract](AI-HEADLESS.md) for reusable JSON examples. Always review the actual report and approve the listed repairs before application; deterministic corrections first, AI only for remaining implementation logic.
