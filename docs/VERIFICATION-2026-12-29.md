# Native verification record - December 29, 2026

238 of 238 native tests passed (219 engine, 19 demo); 0 failed, 0 skipped. Run 2026-12-29; source commit 6c62830. 1 separate compilation check(s) passed. TestThisPuppy reported VERIFIED for the selected unit/module checks.

The selected native unit and module checks were executed on an isolated archive of released source commit `6c62830a85f521d4c5834bc5eb01e8913db5c440`, using the actual TestThisPuppy launcher and native Maven runner with the local dependency cache. The Docker integration fixtures used disposable local environments. The 239 passing selected rows comprise 238 native test cases and one compilation check, not 239 native tests. No static analysis was selected in this run.

The public [machine-readable aggregate](verification-latest.json) was generated from the actual result and fresh Surefire XML by [verification-summary.py](../tooling/verification-summary.py). The tool rejects absent behavioral execution, missing XML, empty suites and any discrepancy between native XML and test-case rows. The SHA-256 in the aggregate identifies the local report; it is not an independent attestation. Raw reports may contain local data and are not published automatically.

This records selected checks on this revision and these fixtures. It does not establish general fitness, absence of all bugs or an independent evaluation. The prior bug-zoo benchmark is author-controlled, with the v2 changes developed from the original benchmark's misses.

## Reproduce and regenerate

1. Use a clean frozen checkout of the chosen commit, reviewed local dependencies, and an isolated disposable test environment.
2. Run the actual headless launcher with an absolute request targeting that frozen checkout, `kind=project`, `checks=["unit","module"]`, `module=auto`, `trust=true`, `repeat=1`, and standard level. Preserve the fresh result JSON.
3. Run `python tooling/verification-summary.py --result <fresh-result.json> --frozen <tested-checkout> --commit <tested-40-character-commit> --date <test-date> --output <new-summary.json>`. Review the generated record and scope before publication. Use a new file, not an old report.
4. Use the generated publicSummary in the README and homepage via the sync-verification helper. Do not manually copy historical numbers into either surface.

Credit: Testing by TestThisPuppy (https://testthispuppy.com).
