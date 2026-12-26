# TestThisPuppy: Live CSS inspector

Inspect and experiment with a reviewed **local test application** in a separate Selenium Chrome browser even when the application's developer-tools UI is disabled or unavailable. This facility does not bypass an administrator's security policy, launch an existing Chrome profile, connect to the user's open browser, or change the browser/system configuration. It requires Python 3 with the user's installed Selenium package, a compatible **installed** Chrome and ChromeDriver, and Tk for the optional native human interface. It does not download these dependencies. All checks, previews, and screenshots are local.

## Human interface

Launch from the TestThisPuppy checkout:

    python style-inspector/style_gui.py

Or prefill installed paths:

    python style-inspector/style_gui.py --chrome "C:/Program Files/Google/Chrome/Application/chrome.exe" --driver "C:/path/to/chromedriver.exe"

1. Enter the local test URL with port, executable paths, and a new output folder. Explicitly confirm the test app is authorized. The default opens a new headed browser so you can see changes; turn off **Show dedicated Chrome** to work with the separate headless browser and local screenshots.
2. Enter a **unique CSS selector** and Select / Inspect. The panel displays the actual computed and inline values, the original style attribute, and geometry. Choose a property, type a CSS value and click Preview change. The dedicated browser shows the change, the panel reports the observed before/after computed values and saves screenshots. Restore inline style restores the exact original inline attribute. Export proposal creates a CSS file and JSON manifest without changing source.
3. To make the reviewed change permanent, enter the absolute source project root and explicitly identified relative stylesheet. Review append-only CSS patch displays the exact diff and digest. Only after the user confirms the exact proposal does Approve and verify write the stylesheet, preserving the original bytes in a backup. A fresh Chrome browser independently reads the persisted styles and checks them. If they differ, the tool rolls back its own exact bytes. If concurrent edits make rollback unsafe, it reports manual review and preserves the backup instead.

This is not a general DevTools clone. The selector must match exactly one element on the reviewed page; no pseudo-elements, shadow DOM piercing, cross-frame selection, arbitrary JavaScript, or visual point-and-click selection yet. The current property list covers common colors, borders, typography, dimensions, spacing, layout, alignment and opacity. CSS values go through a narrow syntax gate and Chrome's actual CSS.supports result. URLs, resource-loading properties/functions, custom properties and raw rule text are refused.

## Headed or headless automation

Run the inspector with an explicitly authorized loopback test URL (literal localhost, 127.0.0.1, or ::1; explicit port). A local reject-only proxy and DNS denial prevent ordinary external browser resource requests. This is not a complete sandbox for untrusted applications: app server code and some browser transports are outside the inspector's control. Use only reviewed local app copies with fake data and mock external dependencies. The inspector never sends application source or screenshots to a provider.

Create a reviewed JSON plan such as:

    [
      {"action":"select","selector":"#cart"},
      {"action":"set","property":"color","value":"rgb(0, 100, 0)"},
      {"action":"set","property":"background-color","value":"#ffff99"},
      {"action":"inspect"},
      {"action":"export"},
      {"action":"restore"}
    ]

    python style-inspector/style_inspector.py --url http://127.0.0.1:8000/ --chrome "C:/path/to/chrome.exe" --driver "C:/path/to/chromedriver.exe" --output "C:/path/to/new-evidence" --plan "C:/path/to/plan.json" --trust

Use --headed to show the dedicated browser. Omit --plan to send one JSON command per line interactively; the same actions apply and quit closes the dedicated browser. Restore is always attempted at exit. Output includes JSON lines, a local receipt.json, before/after/restore PNGs, and a proposal CSS and JSON manifest. Source is never changed by this command. A nonzero exit means the requested plan was not complete; a green test assertion is not inferred merely from a screenshot.

## Exact review and source apply

    python style-inspector/style_patch.py preview --root "C:/reviewed/local/project" --stylesheet "src/styles.css" --manifest "C:/path/to/new-evidence/proposal-003.json" --receipt "C:/path/to/new-review.json"

The actual manifest filename is returned by export. Review the receipt's exact diff, root, path, original and proposed hashes, expected computed values and approvalSHA256. Source remains unchanged. Do not invoke the apply command merely because a digest exists. Obtain the human's actual explicit approval of the reviewed operation first.

    python style-inspector/style_patch.py apply-approved --preview "C:/path/to/new-review.json" --approval "<human-approved SHA-256>" --output "C:/path/to/new-apply-evidence" --chrome "C:/path/to/chrome.exe" --driver "C:/path/to/chromedriver.exe"

The selected stylesheet must be an existing relative .css file strictly inside the resolved root, not a path traversal, symbolic link, junction or hard link. The implementation is intentionally append-only; it does not guess which existing CSS rule is responsible, infer a source file from compiled bundles, or rewrite an existing declaration. It rejects stale source and changed review contents, creates a byte-exact backup, and appends only the reviewed override. A fresh dedicated browser independently verifies the requested computed properties without setting inline styles. An ineffective stylesheet or CSS cascade that does not match the preview results in rollback of the exact applied bytes, or manual review if rollback is unsafe. Verification covers the selected element, URL and explicitly previewed properties; other pages, breakpoints, accessibility and CSS source-map behavior require separate tests.

## Verification

Tests require locally installed Selenium/Chrome/ChromeDriver and use only a disposable loopback fixture with no external service. Example PowerShell:

    $env:TTP_STYLE_CHROME = "C:/path/to/chrome.exe"
    $env:TTP_STYLE_DRIVER = "C:/path/to/chromedriver.exe"
    Set-Location style-inspector
    python -m unittest -v test_style_inspector.py test_style_gui.py

Set TTP_STYLE_QA or TTP_STYLE_GUI_QA to a **new** directory to keep fixture, exact review and apply receipts and screenshots in an explicitly selected location. The browser tests explicitly report skip if no browser paths are configured. The Tk test hides the native UI and drives its real button callbacks; only the fixture's approval dialog is mock approved. No human approval is fabricated for any real project.
