# Privacy notice

Updated December 29, 2026.

## Local desktop workbench and VS Code

The standard desktop workbench and VS Code extension run testing on your own computer through the local TestThisPuppy runner. Source code, test data, and reports are not uploaded to a TestThisPuppy server by the default local workflow. Results and settings may be stored locally. The workbench uses browser session storage for its local access token and local storage for the sound preference. The browser communicates with the local runner, not a remote testing service.

## AI access is the user's choice

The default deterministic testing workflow runs local software on your computer. Its testing engines do not require an AI model, consume AI tokens or transmit source code, test data or reports to AI vendors. An AI coding assistant does not gain access to your source merely because TestThisPuppy tests it. An assistant may read anything you independently authorize it to access, including source or reports you share. That access is the user's choice and is governed by the separate AI provider's policies.

The optional failure-analysis configuration (ai.analysis=claude, off by default) sends selected failed-test evidence and log-analysis excerpts to the configured Anthropic service after a failure. Do not enable it for confidential data without an approved review. Separate explicitly configured hosted workflows and reviewed project code or native tools may use authorized network connections. TestThisPuppy is not a network sandbox and does not prevent a separately authorized AI tool from reading or transmitting data.

## Browser-only demo

The public browser lint demo processes pasted source in your browser. It does not upload that source or its lint results to our server. The separately selected HTTP demo sends requests directly from your browser to the authorized address you enter, with browser credentials omitted; that target may receive the request body and other normal HTTP request data.

## Website agreement and browsing

Browsing and reading the website requires no agreement. Browser testing tools require an affirmative acknowledgment; the acknowledgment lives only in the current tab's JavaScript memory while the page is active. It is not transmitted to TestThisPuppy or held on our server, does not set a cookie or use persistent browser storage, and is cleared on reload or when the page or tab closes. The official source download form asks for a separate affirmative checkbox but does not submit an acceptance value or identity. Any optional acknowledgment record in the installed local application is a separate local workflow, not a site record.

## Hosting and usage statistics

TestThisPuppy.com is hosted on Cloudflare. There is no separate TestThisPuppy analytics, advertising or tracking system. Any website usage or performance statistics available to the project come from Cloudflare's own services. Cloudflare's free Web Analytics beacon provides aggregate usage and performance information. Cloudflare may process ordinary request/security information and may set necessary service or security cookies according to its own policies. The reviewed homepage did not issue a Set-Cookie header on December 29, 2026; this is an observation, not a guarantee that Cloudflare can never set a cookie. The website remembers the sound preference in your own browser's local storage.

See [Cloudflare Web Analytics](https://developers.cloudflare.com/web-analytics/about/), [data collection](https://developers.cloudflare.com/web-analytics/data-metrics/data-origin-and-collection/), [Cloudflare cookie guidance](https://developers.cloudflare.com/fundamentals/reference/policies-compliances/cloudflare-cookies/), and [Cloudflare privacy policy](https://www.cloudflare.com/privacypolicy/).

## Upstream vendors and services

TestThisPuppy integrates established, publicly documented open-source testing engines and native toolchains. We select established tools; we do not independently police, certify or speak for their individual privacy policies, terms of service, security practices or handling of information. Each vendor or service retains its own applicable terms. Consult the vendor directly using the [upstream source and license inventory](https://github.com/kenbin64/testthispuppy/blob/main/docs/OPEN-SOURCE-TOOLS.md) and apply your own organization's approved tooling policy. Selecting a widely used tool is not a guarantee of its security, privacy or suitability. Optional supporting infrastructure and external services may have different licenses, terms or privacy practices from the MIT-licensed original integration.

## Optional networked features and contact

The optional hosted dashboard/relay is a separate explicitly configured workflow that stores encrypted job information, progress and results. Optional AI explanations use your selected AI provider only when enabled; dependency downloads or advisory lookups, reviewed project scripts, and tests directed at authorized network targets may communicate with those services. External links and the optional YouTube video are subject to those services' policies. If you email us, your message and contact details are processed by the relevant email providers. Do not send confidential source, credentials or production data.

The project has no commercial advertising or sale of test data. We do not intentionally bundle adware or malware. This is not a security guarantee about every upstream dependency: review and verify software and third-party tools before running them.

Questions or independent feedback: [bingham.kenneth.w@gmail.com](mailto:bingham.kenneth.w@gmail.com?subject=TestThisPuppy%20feedback). Please include TestThisPuppy in your subject.
