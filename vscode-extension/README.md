# TestThisPuppy for VS Code

A thin, local VS Code companion to the existing TestThisPuppy deterministic testing engine. The extension does not replace testing software, contain an AI model, send code to an AI service, or install vendor dependencies.

**Local runner reliability update (December 30, 2026).** The separately installed engine now retries Node Inspector initialization once after a missing response. The extension does not bundle that engine; update the local TestThisPuppy installation separately to receive the fix. Actual self-test: 238/238 native tests in each of three runs, plus three compilation checks. [Recovery verification and reproduction](https://github.com/kenbin64/testthispuppy/blob/main/docs/INSPECTOR-RECOVERY-2026-12-30.md).

## Setup

1. Have a reviewed local TestThisPuppy installation with its prerequisites available. This extension calls its installed `ai.cmd` (Windows) or `ai.sh` (macOS/Linux). Maven's artifacts must already be available in the local cache; the runner uses offline Maven.
2. In VS Code, open the TestThisPuppy activity bar icon and use **Configure Local Runner**. Choose your trusted installation directory. The setting is application-wide and the workspace cannot override it.
3. Open and save a local source file and select **Check Active File (Source Only)**. Source-only results are not behavioral proof.
4. To run project tests, open a trusted local workspace, select **Run Selected Project Tests**, choose the checks, and approve that exact local project run. Native project code may execute with your user permissions and may access networks. Never use production credentials/data.

Read the actual output rows, with verified checks, confirmed test failures, runner problems, incomplete and unverified evidence distinguished. Receipt summary counts are checks, not test cases; each structured evidence row shows the runner, execution and verification status, confirmed-execution flag, and reported case counts (unknown stays unknown). No case count is inferred from a process exit code. Native test-case execution is not evidence that an individual assertion ran; its separate assertion confirmation remains unknown unless independently reported. Older v1 receipts remain readable but are labeled legacy and cannot establish verified test-case coverage. Click findings to navigate to actual reported locations; assertion locations are not necessarily implementation root causes. When a location is unavailable, out of scope, or stale, use the complete actual JSON report. The local HTML report opens only on your explicit command.

**Copy AI Testing Directive** copies the exact installed directive to your clipboard for manual use. **Draft Local Issue from Failed Check** uses the installed ticket builder to create a new local JSON draft only for an observed failed check or confirmed failed test case; unverified runner problems do not become test-failure drafts. Nothing is submitted. Review the draft for confidential data.

## Safety and limits

No automatic repairs, ticket submissions, telemetry, remote API calls, global installs, or vendor changes. Files and reports stay local. Project-native code can access networks depending on its own behavior. One run at a time per extension host; do not run other TestThisPuppy clients against that same checkout concurrently. The extension does not start commands from report data. It writes unique request/result directories in extension-local storage and preserves actual evidence. Source-only runs require saved files.

Currently desktop-only. This extension exposes source and selected project checks, report viewing, location diagnostics, AI directive copy, and local issue drafts. The existing local TestThisPuppy workbench/CLI remains available for other checks and approval-gated repairs. Both the VS Code extension and the original TestThisPuppy engine are [MIT-licensed](https://github.com/kenbin64/testthispuppy/blob/main/LICENSE), with no license fee. The separately installed engine and third-party tools retain their applicable licenses. See the [engine and upstream license inventory](https://github.com/kenbin64/testthispuppy/blob/main/docs/OPEN-SOURCE-TOOLS.md) and [latest published native verification record](https://github.com/kenbin64/testthispuppy/blob/main/docs/verification-latest.json). Optional services and infrastructure may have separate costs.

## Privacy and feedback

The VS Code extension runs the configured local TestThisPuppy engine. Your source, test data and reports remain on your computer during default local runs; request and result files are stored locally by the extension. No extension telemetry is intentionally implemented. Reviewed project code and optional tools may make their own authorized network requests. See the [TestThisPuppy privacy notice](https://github.com/kenbin64/testthispuppy/blob/main/docs/PRIVACY.md). For feedback and independent verification, email [bingham.kenneth.w@gmail.com](mailto:bingham.kenneth.w@gmail.com?subject=TestThisPuppy%20feedback) with TestThisPuppy in the subject.

## Development

Run `npm test` for deterministic extension core tests. The extension has no npm runtime dependencies. Open this directory in VS Code and use F5 with the provided launch configuration to run an isolated development host. Official packaging, when VSCE is locally available: `vsce package`. Verify the final publisher, license and package contents before publication. Never publish without explicit human approval.

Actual product interoperability evidence including executed test results, logs, timings, reproducibility and explicit gaps: [December 29, 2026 report](https://github.com/kenbin64/testthispuppy/blob/main/docs/PRODUCT-INTEROPERABILITY-2026-12-29.md).

**Terms and responsible use.** Read the [Terms of Service and Responsible Use](https://github.com/kenbin64/testthispuppy/blob/main/docs/TERMS-OF-SERVICE.md). Read and agree to the terms before using the official distributed software. The official website download flow asks for affirmative acknowledgment; no TestThisPuppy.com account or server-side acceptance record is required for default local use. The MIT License and upstream licenses remain unchanged.

**License scope and bug reports.** MIT covers only the original TestThisPuppy integration; it does not claim ownership of or change any upstream vendor license. See the [individual open-source tool licenses](https://github.com/kenbin64/testthispuppy/blob/main/docs/OPEN-SOURCE-TOOLS.md). Report reproducible bugs or version incompatibilities at [bingham.kenneth.w@gmail.com](mailto:bingham.kenneth.w@gmail.com?subject=TestThisPuppy%20Bug%20Report) with TestThisPuppy in the subject. Include the affected tool/version, reproduction, actual/expected outcome and sanitized evidence. [Actual browser Lite audit verification](https://github.com/kenbin64/testthispuppy/blob/main/docs/LITE-INTEROPERABILITY-2026-12-29.md).

**AI data boundary.** The default deterministic local runner does not send your source, test data or reports to AI vendors. An AI assistant only receives information if you independently authorize its access, share data with it, or explicitly configure an optional AI integration; reviewed native code and optional tools may separately use networks. See [privacy notice](https://github.com/kenbin64/testthispuppy/blob/main/docs/PRIVACY.md).

**Individual vendor policies.** TestThisPuppy integrates established tools but does not speak for or independently certify upstream vendors' privacy policies, terms or security practices. Consult the respective vendors directly and follow your organization's approved tooling policy. See the [privacy notice](https://github.com/kenbin64/testthispuppy/blob/main/docs/PRIVACY.md) and [upstream source inventory](https://github.com/kenbin64/testthispuppy/blob/main/docs/OPEN-SOURCE-TOOLS.md).
