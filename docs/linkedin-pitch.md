# TestThisPuppy: the elevator pitch (LinkedIn article opener, 2026-11-20)

Hook line (title or first sentence):

QA in a box. Point it at your running app and it tells you what is actually broken.

The pitch:

Most code checkers read your code. TestThisPuppy runs it. You point it at a live Spring Boot application and it drives the real thing over HTTP and through the browser, against a throwaway PostgreSQL database in Docker that it restores exactly when it is done. No mocks, no fixtures to maintain, no leftover test data. On its first run against a real project it found four real bugs.

Then it does the part nobody does: it tests the tests. Using mutation testing it plants bugs in your code and checks whether your test suite notices. On one project with 99 percent line coverage, the tests caught 31 of 41 planted bugs. Coverage said 99. The truth was 76.

The numbers are published. On a pre-registered, hand-audited benchmark of 21 planted defects, TestThisPuppy found 10. SonarQube found 8, SpotBugs 6, ZAP 3 and OSV-Scanner 1. Every miss is listed next to every hit.

It needs no AI. Not a single token. Every check is deterministic software, and the optional AI explainer is exactly that: optional. It is free and open on GitHub as a Java 21 desktop app, and there is a lightweight browser version at playbutterflyfx.com/testthispuppy for HTTP checks and code snippets that runs entirely on your machine and uploads nothing.

Links: github.com/kenbin64/testthispuppy and playbutterflyfx.com/testthispuppy

Notes for the full article (not for publication):
- Every number above is from Ken's measured runs; nothing rounded up. 31 of 41 = 75.6 percent, stated as 76.
- "No AI needed" is the wording; never "no AI inside" (the paid Claude explainer exists).
- Job-search-safe tone: a tool announcement, no commentary on employers or the industry.
