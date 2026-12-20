# Programming modules

Use the existing TestThisPuppy command with a language module and a reviewed local project. On Windows:

```powershell
check.cmd module java C:/code/my-maven-app --trust
check.cmd module dotnet C:/code/my-solution/App.sln --trust
check.cmd module python C:/code/my-python-app --trust --python-runner pytest
check.cmd module node C:/code/my-node-app --trust
check.cmd module typescript C:/code/my-typescript-app --trust
check.cmd module auto C:/code/my-project --trust --out C:/code/qa-report
```

On macOS or Linux, use `./check.sh` instead of `check.cmd`. Quote paths containing spaces.
Build TestThisPuppy first with `mvn -q install -DskipTests` from its repository.

| Module | Checks | What the target needs |
| --- | --- | --- |
| Java | Existing Java source, Java bytecode, and dependency checks; Maven tests; PIT when configured. | Maven project with a root `pom.xml`. The existing tool prerequisites still apply. |
| .NET / C# | `dotnet build`, followed by `dotnet test --no-build --no-restore`. Captures the tool output. | Matching installed SDK, a `.sln` / `.slnx` or `.csproj`, and the project's own test setup. Building may restore dependencies. |
| Python | Syntax compilation without importing or bytecode output, then pytest or unittest discovery. | Python 3 on PATH or in the project's `.venv` / `venv`. Install pytest yourself if selected. An explicit pytest configuration selects it automatically; otherwise the default is unittest. |
| Node.js | Syntax of `.js`, `.mjs`, and `.cjs` files, then the declared npm test script or Node's built-in test runner. | Node.js and a `package.json`. A declared test script may require the project's installed dependencies. |
| TypeScript | Project-local `tsc --noEmit` and the declared npm test script, if present. | `tsconfig.json`, Node.js, and TypeScript installed in the project's `node_modules`. No toolchain is auto-installed. |

Use `--no-tests` for only the syntax, build, or type-check step. For Java this preserves the QuickCheck semantics: add `--no-mutation` as well to skip PIT. Use `--python-runner pytest` or `--python-runner unittest` to override Python detection. `auto` uses project markers; if the folder matches multiple ecosystems, select one explicitly. TypeScript takes precedence over the Node.js marker when both are present in a single JS/TS project.

All modules write `report.html` and `report.json` to `--out` (default `puppy-check`). The new adapters also keep tool logs. A missing tool or failed command does not pass. When supported discovery finds no tests, the report labels that step skipped rather than claiming tests passed. A custom npm test script reports its own exit status; inspect the log for its actual test count. The new adapter commands time out after five minutes.

`--trust` is explicit consent to run the selected local project's tools and tests. A build or test may execute project code, write generated files, or contact dependency feeds. The flag does not sandbox those tools. These modules complement the existing HTTP, browser, PostgreSQL and Windows desktop checks; they do not change those run modes.


## Current test orchestration and approval workflow

The local workbench and headless interface now expose individual/all applicable checks, reusable profiles, explicit Node CommonJS cases, Selenium DOM mapping and functional workflows, loopback HTTP API contracts, isolated Docker service virtualization with disposable PostgreSQL, and comparison with a prior passing regression profile. See [Interactive workflow](INTERACTIVE-WORKFLOW.md) and [Headless contract](AI-HEADLESS.md) for supported languages, configurations and limitations. Tests and guarded deterministic repair run in software without AI tokens. AI is optional for direction and interpretation; the human approves the exact listed fixes and signs off on the unchanged rerun. Use canned third-party responses and mock hit counts instead of contacting other APIs.
