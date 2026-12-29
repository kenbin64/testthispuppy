# Browser Lite interoperability and audit verification — December 29, 2026

The actual shipped browser files were served on a disposable loopback HTTP server and exercised in real headless Chromium 159.0.8154.113; external network resolution was disabled. This is developer-controlled evidence, not independent certification.

- [Original browser execution receipt](lite-original-interoperability.json): actual ESLint and CSSTree positive/negative static checks, expected mixed HTTP result (1 passed, 1 failed), two direct local target requests with no cookie header, observed asset requests and no pasted source upload in the measured scenario.
- [Exact released Lite audit verification](lite-audit-verification.json): actual website agreement gate, default-enabled individual vendor options, both disabled vendors invoked zero times, real enabled static analysis, expected negative checks/reports, and downloadable local JSON records containing tool, UTC timings, outcome, operations and user-selected exclusions.
- These are separate browser-specific checks, not additional native source unit tests or universal privacy/security certification. The browser-only demo cannot authenticate an operator; receipts state this explicitly. No fixes were applied. No production services, production data, or external target APIs were used.

For a bug or version compatibility report, email [bingham.kenneth.w@gmail.com](mailto:bingham.kenneth.w@gmail.com?subject=TestThisPuppy%20Bug%20Report), with TestThisPuppy in your subject. Include tool/engine versions, steps to reproduce, expected and actual outcomes and a sanitized audit receipt. Do not send confidential source or credentials.

The original TestThisPuppy integration is separately MIT-licensed. Upstream open-source testing engines retain their own respective licenses and attribution; optional supporting platforms and services retain separate terms.
