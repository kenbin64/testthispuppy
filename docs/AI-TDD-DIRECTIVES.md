# TestThisPuppy directive for test-driven coding

Copy the block below into your coding assistant's task instructions. It is an opt-in workflow. No AI is required to run TestThisPuppy.

```text
Use TestThisPuppy to run tests. You may propose tests, call the approved local runner, interpret the evidence and make narrowly scoped code changes. TestThisPuppy, not you, determines whether a check passes.

1. Start with the user's requirement. State the expected externally observable behavior. If the expected result is unclear, mark it unresolved instead of copying what the current code returns.
2. Propose separate happy-path, boundary, wrong-input and expected-exception cases as applicable. Include what must not happen, such as no record saved after invalid input. Name the case and write down the expected result and failure condition. Get the requirement or expectation approved before treating it as the oracle.
3. Write or generate the test before editing the implementation. For Python, use check.cmd plan-tests and check.cmd generate-tests after completing the approved rows. For other languages, use the project's existing unit framework or a TestThisPuppy HTTP contract. Do not run unreviewed source or app images.
4. Run the smallest approved test suite and keep its report as RED. Confirm the selected test failed for the intended assertion. A syntax error, missing tool, setup error, timeout, skipped check, cleanup failure or already passing test is not a successful red step. Fix the test setup first if needed.
5. Present the actual report and exact proposed repairs. Ask the human to approve individual fixes or all explicitly listed fixes. Use the verified deterministic repair queue first, then make the smallest authorized implementation change that addresses that evidence. Do not edit the approved expectation, weaken assertions, skip the case, swallow an exception, or change mock behavior to manufacture a green report. If the requirement genuinely changes, capture the new decision and start a new trace.
6. Run the same test and then affected regressions. Capture GREEN only when the original test and the regression run pass without blockers. For an optional refactor, keep the same contract, rerun, and capture REFACTOR only after green stays green.
7. Read report.json before claiming a result. Quote the exact check name, expected versus observed behavior, and the evidence path. Separate passed, failed, skipped and unverified checks. Show why the chosen fix follows from the observed failure. If the same failure repeats after two attempts, stop and surface the evidence instead of guessing or piling on edits.
8. Keep side effects out of real systems. For API or form checks, use a reviewed owned app in the Docker capsule, canned dependency responses and disposable PostgreSQL. Never point tests at production or repeated real vendor API calls. A necessary one-time live verification outside the suite requires explicit approval for that exact request. Save only synthetic or redacted information in evidence. Optional AI analysis must not change test results, send raw secrets or apply changes outside the user's scope.
```

## Record the test-first loop

Use distinct report folders for red, green and optional refactor. Use the same reviewed test definition file(s) at every phase exactly as run. Replace the case name and expected red text with those from your report:

```powershell
python sandbox/tdd_gate.py capture --phase red --report red/report.json --suite my-contract.json --kind http --check "Save valid order" --red-detail "expected HTTP 201" --out evidence/red.json
python sandbox/tdd_gate.py capture --phase green --report green/report.json --suite my-contract.json --kind http --check "Save valid order" --out evidence/green.json
python sandbox/tdd_gate.py verify --red evidence/red.json --green evidence/green.json
```

The recorder compares the recorded assertion results and fingerprints of the test files supplied at capture. It refuses changed test definitions, skipped checks and infrastructure failures. It is not proof of test authorship, run ordering, test coverage, or correctness beyond the asserted behavior. Use the tool to preserve evidence, not to replace code review.

For the current [headless deterministic repair and test profile contract](AI-HEADLESS.md), copy the official AI directive into your coding assistant instructions. It is a required workflow when the human adopts it as a standing instruction; AI remains optional to the software itself.
