# TestThisPuppy product interoperability evidence - December 29, 2026

This tests **TestThisPuppy itself** by running its actual software against disposable fixtures and genuine upstream runners. It is developer-controlled evidence, not independent certification. AI assisted with orchestration and documentation; actual verdicts came from executing the software and native tools.

| Executed scope | Actual outcome |
|---|---|
| Internal-mode functional checks | 52 passed, 0 failed, 0 skipped, 0 review |
| PIT mutation benchmark on the demo fixture | 53/53 generated mutants killed; 79/79 lines in mutated classes covered; 8 tests examined, 91 mutation-triggered runs |
| Browser/API adapter contracts | 5/5 matched expected exit and evidence |
| Canonical certification contracts | 37 matched, 0 mismatches, 4 explicitly unverified out of 41 |
| Additional native cross-runner scenarios | 7/7 matched expected receipt outcomes |
| Cross-runner digest integrity | 41/41 request hashes; 48/48 unique log/native-report hashes matched |

These are distinct scopes, not additive to the 238 native self-tests. Negative fixtures must return failure or incomplete when appropriate; a matching contract does not turn deliberately defective code into a passing test.

## How obtained

- Frozen released source: [b7f7fab](https://github.com/kenbin64/testthispuppy/tree/b7f7fabce894672a06061348b220751ad41ff459). Cross-runner snapshot [f4e253a](https://github.com/kenbin64/testthispuppy/tree/f4e253a5a43ef594990172758a042179810c5fa8) differs only in README documentation.
- Real Maven build: mvn -o -B -DskipTests package (build only), then the actual internal-mode runner from the puppy module: mvn -q exec:java -Dexec.args=puppy-product-verification.properties. Copy the released puppy-internal.properties and change only the loopback app port (both locations), bind address and report filename. Existing cases and expected results unchanged. Use local dependencies, Docker, PostgreSQL 16, and headless Chrome/Selenium. The test creates a disposable database; after execution, restoration matched its initial snapshot exactly and the container was removed.
- The actual product report includes per-row elapsed milliseconds; its console log contains execution results and the PIT native report contains per-mutation outcomes. These are single-machine observed timings, not comparative performance claims.
- Released browser/API certification adapters executed genuine local HTTP and Selenium fixtures, including expected green, red and unverified mapping outcomes. The cross-runner matrix additionally exercised Node, pytest, unittest, .NET/xUnit, Maven/JUnit, Vitest and TypeScript integrations using actual processes and native reports.

## Evidence files

- [Machine-readable individual results, timings and original artifact SHA-256 hashes](product-interoperability-2026-12-29.json)
- [Sanitized actual console log](product-interoperability-console-2026-12-29.txt)
- [Original native PIT mutation XML](product-interoperability-pit-2026-12-29.xml)
- [Cross-runner scenario matrix, method and results](cross-runner-evidence.md)
- [Cross-runner per-case receipts and artifact digests](cross-runner-evidence.json)
- [Separate native source self-test evidence](verification-latest.json)

## Limits and reproducibility

The sanitized console excerpt and JSON preserve actual outcomes, timings, statuses and original hashes, with local paths and sensitive fixture details removed. Raw originals are locally retained; a hash alone is not a substitute for independent reproduction. Four contracts (T014, T015, T016, T022) remain unverified; no supported genuine adapter existed for those cases. The Chromium CDP version warning appeared, but the executed Selenium cases completed; CDP-specific capabilities are not certified. Live OSV advisory lookup and every optional adapter/platform were not exercised. No production databases or external live APIs participated. Upstream projects retain their respective licenses and own testing regimes.

## Audit context and actions

Kenneth Bingham authorized this developer-controlled local run. AI assisted with orchestration and documentation; deterministic TestThisPuppy and the native runners executed and produced the verdicts, not an AI simulation. No authenticated operator identity is asserted. The original functional report has a local timestamp and row elapsed times, not a separately recorded per-step UTC timestamp. The original process log identifies the actual environment and native operations; runner versions appear where observed. The disposable database was restored and its container was removed. No production-code fixes were applied during this verification. Recommended follow-up: add genuine adapters for the four unverified cases and expand separately verified optional-tool/platform coverage. Add consistent structured audit metadata to future runs; do not infer unrecorded identities, timestamps or versions.
