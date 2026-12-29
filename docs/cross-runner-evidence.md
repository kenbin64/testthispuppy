# TestThisPuppy cross-runner product verification

Run: 2026-12-29 | Frozen source commit: f4e253a5a43ef594990172758a042179810c5fa8

This is a local product interoperability and behavior check, not an independent external certification. The same released launcher processed genuine disposable fixtures and native reports. Expected failing and incomplete fixtures are deliberately included.

**Canonical certification harness:** 37 scenario contracts matched; 0 mismatched; 4 explicitly unverified of 41 declared cases.

**Additional cross-runner cases:** 7 of 7 matched their defined receipt outcomes. This is not an all-green claim for intentionally broken fixtures.

| Fixture / installed runner | Actual exit | Verification | Behavior executed | Reported cases | Contract |
|---|---:|---|---|---|---|
| Python pytest 9.1.1 mixed fixture | 1 | FAILED | true | pytest: 3 discovered, 1 passed, 1 failed, 1 skipped | PASS |
| Python unittest pass fixture | 0 | VERIFIED | true | unittest: 1 discovered, 1 passed, 0 failed, 0 skipped | PASS |
| .NET VSTest/xUnit mixed fixture | 1 | FAILED | true | dotnet: 3 discovered, 1 passed, 1 failed, 1 skipped | PASS |
| Maven Surefire/JUnit mixed fixture | 1 | FAILED | true | surefire: 1 discovered, 0 passed, 1 failed, 0 skipped; surefire: 1 discovered, 1 passed, 0 failed, 0 skipped; surefire: 1 discovered, 0 passed, 0 failed, 1 skipped | PASS |
| Vitest 3.2.7 mixed fixture | 1 | FAILED | true | vitest: 4 discovered, 1 passed, 1 failed, 1 skipped, 1 TODO | PASS |
| TypeScript 7.0.2 module-only | 3 | INCOMPLETE | false | none confirmed (static only) | PASS |
| TypeScript 7.0.2 module + native test | 0 | VERIFIED | true | node: 1 discovered, 1 passed, 0 failed, 0 skipped | PASS |

## Complete certification case matrix

| Case | Expected TTP exit / behavioral evidence | Actual exit / behavioral evidence | Contract |
|---|---|---|---|
| T001 good | [0] / True | 0 / True | PASS |
| T002 arithmetic failure | [1] / True | 1 / True | PASS |
| T003 source syntax error | [1, 2] / False | 1 / False | PASS |
| T004 empty project | [3] / False | 3 / False | PASS |
| T005 invalid request | [2] / False | 2 / None | PASS |
| T006 default zero tests | [3] / False | 3 / False | PASS |
| T007 TAP zero tests | [3] / False | 3 / False | PASS |
| T008 all skipped | [3] / False | 3 / False | PASS |
| T009 all TODO | [3] / False | 3 / False | PASS |
| T010 pass plus required skip | [3] / True | 3 / True | PASS |
| T011 noop print | [3] / False | 3 / False | PASS |
| T012 crash before assertions | [1, 2, 3] / False | 1 / False | PASS |
| T013 missing executable | [1, 2, 3] / False | 3 / False | PASS |
| T014 missing native report | [2, 3] / False | not executed | UNVERIFIED |
| T015 malformed native report | [2, 3] / False | not executed | UNVERIFIED |
| T016 stale native report | [2, 3] / False | not executed | UNVERIFIED |
| T017 timeout | [2, 3] / False | 3 / False | PASS |
| T018 cancelled test | [1, 2, 3] / False | 1 / False | PASS |
| T019 untrusted execution | [2, 3] / False | 2 / None | PASS |
| T020 repeat pass | [0] / True | 0 / True | PASS |
| T021 first pass second fail | [1] / True | 1 / True | PASS |
| T022 contradictory report | [2, 3] / False | not executed | UNVERIFIED |
| T023 unsupported reporter | [2, 3] / False | 3 / False | PASS |
| T024 ANSI color spec output | [0] / True | 0 / True | PASS |
| T025 Unicode test name | [0] / True | 0 / True | PASS |
| T026 static only | [0, 3] / False | 3 / False | PASS |
| T027 multiple suites | [0] / True | 0 / True | PASS |
| T028 partial fail evidence | [1] / True | 1 / True | PASS |
| T029 assertions count unknown | [0, 3] / True | 0 / True | PASS |
| T030 refuse overwrite | [2] / False | 2 / None | PASS |
| T031 source changed fresh verify | [1] / True | 1 / True | PASS |
| T032 missing dependency | [1, 2, 3] / False | 1 / False | PASS |
| T033 fail among passes | [1] / True | 1 / True | PASS |
| T034 expected differs actual | [1] / True | 1 / True | PASS |
| T035 empty stdout exit zero | [2, 3] / False | 3 / False | PASS |
| T036 fake TAP summary no real tests | [2, 3] / False | 3 / False | PASS |
| T037 fake spec summary no real tests | [2, 3] / False | 3 / False | PASS |
| T038 explicit manual unit expected result | [0] / True | 0 / True | PASS |
| T039 explicit manual unit expected exception | [0] / True | 0 / True | PASS |
| T040 explicit manual unit wrong exception | [1] / True | 1 / True | PASS |
| T041 explicit timeout plus separate good case | [3] / True | 3 / True | PASS |

## Limits
- Not third-party certification, not universal compatibility or proof of defect-free software.
- No production code, external live APIs or dependency downloads were used. Existing local toolchains/caches supplied dependencies. Vitest/TypeScript use a shared already-installed dependency tree for resolution, with new local Vite cache configuration.
- Native fixture code was copied unchanged for Python, unittest, .NET, Maven and Vitest; the TypeScript fixture was independently authored as a disposable test.
- T014/T015/T016/T022 are unverified: no supported genuine missing/malformed/stale/contradictory report adapter in the existing harness. T018 confirms pre-abort does not falsely certify; a native numeric cancelled counter is not verified.
- Model-free product verdicts are separate from scenario expectations checked by the certification harness; test-case counts do not imply assertion counts.
- Raw local request/report/log files remain outside this sanitized publication; one TRX artifact basename has local username/host redacted, while hashes refer to exact locally retained artifacts. This run is separate from the 238 native source self-test tally.

Verified request SHA-256 equality: 41/41; unique reported native/log artifact digest equality: 48/48.

See companion cross-runner-evidence.json for per-row counters, status, artifact hashes, and test scope.
