# Native tool version profiles

This local optional CLI inspects a reviewed project's package metadata and calls its existing native tools. Requires the user's installed Node.js. No framework or linter versions are bundled or automatically upgraded.

PowerShell commands from the TestThisPuppy directory:

    node tooling/native-tools.mjs profile C:/local/project C:/local/new-profile.json
    node tooling/native-tools.mjs test-plan C:/local/project C:/local/new-plan.json
    node tooling/native-tools.mjs test-approved C:/local/new-plan.json APPROVED_SHA256 C:/local/new-result.json

Review the exact plan and obtain real human approval before execution. The digest links execution to that plan and its detected tool metadata, but cannot authenticate the person approving it. Test scripts can execute arbitrary project code. Use reviewed disposable local code; CI mode and npm offline do not sandbox scripts or prevent all network access. The result identifies runner version, process status and native output. Node built-in TAP totals provide a runner-reported count; other zero exit statuses are explicitly unverified counts, never blanket success.

The profile distinguishes declared ranges, exact npm lockfile versions and installed manifest versions, including Angular, AngularJS, React, Next.js, TypeScript, Vitest, Jest, Jasmine, Karma, ESLint and Stylelint. It records available local Node/npm versions. For Angular it reads workspace test builders. Configured npm test script takes precedence; the single unambiguous Angular CLI target can run directly with local CLI and --watch=false. Missing recognized runners or mismatching lock versions are blockers, not passes. No pnpm/yarn execution, monorepo/workspace resolution, semver compatibility inference, browser debugging, or full native-language toolchain enumeration. Other language markers include Maven, Gradle, .NET, Python, Go, Rust, PHP Composer, and Ruby Bundler. Detection only for tools without a verified adapter; the existing TestThisPuppy modules cover Java Maven, Python, C#, Node and TypeScript. Use those modules and their own installed tooling to run their full test suites. This command is not a replacement for full TestThisPuppy verification.

## Linter cache

    node tooling/native-tools.mjs lint-plan C:/local/project eslint 9.39.1 C:/local/new-lint-plan.json
    node tooling/native-tools.mjs lint-install-approved C:/local/new-lint-plan.json APPROVED_SHA256 C:/local/new-install-receipt.json

User chooses exact ESLint or Stylelint version; a matching project-local install wins. Otherwise the default cache is ~/.testthispuppy/native-tools/<tool>/<version>. An alternate cache path can be supplied as the last lint-plan argument, outside the project. Existing cache package and npm lock version plus local executable are verified and reused without downloading. Missing version yields a specific install proposal. No automatic upgrades, package changes or fetching other packages arbitrarily. The approved installation uses the local npm CLI with an exact root version and isolated prefix; package scripts disabled, no audit/fund. npm resolves transitive packages at initial approved install; lockfile records those resolutions. No compatibility claim: each project's plugins/config and actual lint results still require their native tooling checks. Review the external registry request, exact version, dependencies and target cache with the human before approved install. The separate approved lint run below executes the cached or project-local exact linter. Incomplete or mismatching cache is rejected rather than silently upgraded.

## Approved lint execution

    node tooling/native-tools.mjs lint-run-plan C:/local/project eslint 9.39.1 src/app.js eslint.config.js C:/local/new-lint-run.json
    node tooling/native-tools.mjs lint-run-approved C:/local/new-lint-run.json APPROVED_SHA256 C:/local/new-lint-result.json

The plan selects one source file and explicit config inside the local project, using the reviewed project as working directory. It records the exact selected executable, version, config/source hashes, and related package/lock metadata; review the exact plan before execution. No fix flag; configuration and plugin code may still perform arbitrary behavior, and no sandbox is promised. Native JSON must identify the selected source and report valid counts/findings. Error exit with lint diagnostics is different from configuration failure, missing output, and ignored/unverified source. Statuses: native-lint-clean, native-lint-warnings, native-lint-findings, native-lint-error, native-lint-unverified. Any actual findings or infrastructure error return exit 1; warnings/unverified return exit 3. The offline fixtures execute mocked eslint/stylelint package executables with native-shaped output; no actual linter packages were fetched or executed. Do not interpret this as verified against a real framework/linter installation.

## Verification

    node --test tooling/native-tools.test.mjs

Fixture tests exercise profile detection, real local native Node/npm tests, approval rechecks, and a mocked install/reuse receipt. Framework profiles and CLI command construction use synthetic local metadata, not live Angular/React tests. No external network or actual package install was performed for these fixtures.
