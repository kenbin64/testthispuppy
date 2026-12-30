# Node Inspector initialization recovery, December 30, 2026

A released TestThisPuppy self-test reproduced an intermittent Runtime.enable timeout. The recovery is limited to one retry of that idempotent initialization command on the same open Inspector connection; execution, breakpoints, and stepping are never replayed. The original cause of a missing or late reply is not independently established.

| Native test evidence | Released baseline | Corrected candidate |
| --- | ---: | ---: |
| Full native test executions (three runs) | 714 | 714 |
| Passed | 713 | 714 |
| Failed | 1 | 0 |
| Skipped | 0 | 0 |
| Compilation checks passed | 3 | 3 |
| Total elapsed seconds | 422.2 | 315.7 |

The original source was not changed to make tests pass; all 238 existing tests per run remained unchanged. The working application separately passed all 238 native tests and one compilation check. The timing difference is descriptive, not evidence that this fix causes a speedup.

## Controlled missing-acknowledgement probe

The two native Node tests use the real debugger adapter, real Node subprocess, and real local Inspector WebSocket. A test-only wrapper deliberately withholds one or two actual Runtime.enable acknowledgements. The uncorrected adapter failed both expectations; the corrected adapter recovered when one reply was withheld, and stopped safely when both were withheld. This is a controlled fault injection, not a claim that the original intermittent failure was caused by precisely that mechanism.

Run the published probe through the unchanged local TestThisPuppy runner by setting TTP_PROBE_ADAPTER to the absolute path of the reviewed adapter (puppy/src/main/resources/debug/node-debugger.cjs) and choosing the local certification/inspector-recovery directory, Node module, unit checks, and explicit execution trust. This uses the real adapter, not a simulated debugger.

Source runtime commit: cf7538ce3f095ff3503d7eee6b669d8d6e60ae89. See the [sanitized machine-readable evidence](inspector-recovery-2026-12-30.json). Evidence hashes refer to the actual local structured receipts; unredacted paths and logs are not published.

This is developer-controlled verification of the integration, not independent third-party certification or proof that every debugger failure has been eliminated.
