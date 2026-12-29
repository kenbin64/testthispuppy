# TestThisPuppy separate acceptance harness

This test harness is separate from the implementation and exercises frozen code against predefined expectations. It is an author-directed internal acceptance harness, not independent third-party certification or an externally blinded benchmark. It generates only disposable, locally owned fixtures and never rewrites the original drive or extra fixture directories. Read-only baseline receipts are identified by exact file path and SHA-256. Every invocation requires a new output directory.

Run native evidence preparation:
```powershell
python C:\projects\testthispuppy\certification\certify.py --output C:\projects\testthispuppy\certification\runs\native-unique
```

Run actual launcher verification, serially when the build owner confirms readiness:
```powershell
python C:\projects\testthispuppy\certification\certify.py --app C:\path\to\frozen-snapshot --ai --output C:\projects\testthispuppy\certification\runs\release-unique
```

Use --cases T001 T002 to run a subset. Review each output directory's certification.json and certification.md, source files with initial hashes, native output logs, actual ai.cmd CLI exit and JSON receipts. Overall runner exits 1 for a contract failure, 3 for unverified cases, 0 only if all selected cases were verified.

Expectations are predefined in certify.py. Node's ordinary test-case counts are not necessarily assertion counts; a case without explicit assertion may legitimately pass the framework, but no fabricated assertion count may be inferred. A mixed pass/required skip must not receive an overall pass. Source-only checks do not establish behavioral verification. Malformed, missing, contradictory and stale native reports need a report-producing adapter and are currently explicitly unverified, not simulated with made-up native output. T017 uses a bounded genuine explicit test timeout. T031 intentionally changes disposable implementation (not expectations) between verification runs. T030 writes an overwrite sentinel only in a new run directory and requires it to be preserved. TestThisPuppy repair approval flow is not exercised by these scenarios.

Scope: local JavaScript/npm/Node and headless result contract only. Browser, API, desktop and additional language adapters require separate true runtime tests. Native runner logs may be incomplete if a machine or process hangs; the outer launcher timeout is not a framework verdict. This harness never sends requests to remote services, installs dependencies, alters existing user browsers, or runs production code.


Frozen snapshot must contain actual ai.cmd, root pom.xml, puppy/pom.xml and puppy/src copied from the candidate revision. A new headless report directory is isolated by a per-process Maven property; no canonical build target is used.


Supplementary independent checks:

```powershell
python C:\projects\testthispuppy\certification\mutation.py --output C:\projects\testthispuppy\certification\runs\mutation-unique
python C:\projects\testthispuppy\certification\adapters.py --app C:\path\to\frozen-snapshot --driver C:\path\to\chromedriver.exe --output C:\projects\testthispuppy\certification\runs\adapters-unique
```

The mutation exercise uses four explicit unchanged assertions to detect synthetic mutations. It reports detected, surviving, invalid, equivalent-by-construction and unverified categories separately. The adapters exercise uses a disposable loopback cart endpoint, actual Selenium headless browser through the runner, and a read-only map. Browser and API expected failures must remain failures. Desktop refusal component checks are separate; no desktop controls are exercised by this harness.

All runs, source snapshots, native logs, and results remain under ignored runs/ (or the explicitly selected external output path). Do not commit raw local reports.

T001–T035 are the primary acceptance contract; T036 and T037 are adversarial fabricated reporter summaries; T038–T041 supplement explicit manual unit assertions, expected exceptions, and a mixed timeout followed by an independent successful assertion. Changes to the runner are reverified using identical previous fixture expectations. A component-only result does not replace an unverified launcher scenario.
