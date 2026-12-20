# Local paste-and-lint workbench

On Windows, run `.\lint.cmd` from the TestThisPuppy checkout. On macOS or Linux, run `python3 sandbox/lint_local.py`. A working Python 3.11+ is needed to start the local form. Open http://127.0.0.1:7781/, select the language and version, paste the snippet and select **Run lint**. No snippet is uploaded, saved by the service, compiled into runnable code, or executed. The result distinguishes a syntax diagnostic, a formatting suggestion, and a missing tool.

## Supported profiles

| Selection | What the local adapter checks |
| --- | --- |
| Java | JDK syntax parser; a complete compilation unit. Project-level Maven, JVM behavior and PMD are separate checks. |
| C# / .NET | Selected local SDK's Roslyn syntax tree and guarded whitespace preview. No emit or execution of the snippet. |
| Python | Selected CPython compiler's syntax and indentation checks, without executing the generated code or writing bytecode. |
| JavaScript / React JSX | Selected ECMAScript grammar, selected ESLint rules, and Prettier preview when available. JSX syntax is not React rendering or hooks validation. |
| TypeScript / React TSX | Selected TypeScript version's parser and optional Prettier preview. Use the project module for type checking with dependencies. |
| JSON | RFC 8259 syntax, duplicate keys, and preview that preserves original number and string spellings. |
| XML | XML 1.0 tag and attribute well-formedness. DTD and entity declarations are refused. Indentation is preview-only and can be withheld where whitespace carries meaning. No XSD validation without a schema. |
| HTML / CSS | HTML parser and Prettier preview; selected Stylelint rules for CSS. This does not cover accessibility, layout or browser behavior. |
| SCSS / Less | Local Prettier parsers and formatting preview. No imports or preprocessors are executed. Indented `.sass` is not this SCSS profile. |
| Go | Version-matched SDK's gofmt parser and formatting preview. No module build, dependency downloads or execution of the snippet. |
| PostgreSQL SQL | Versioned pglast parser and SQL formatting. Parses prepared statements and placeholders; does not connect to PostgreSQL, bind values, run SQL or prove that the production code uses parameters. |

Where a formatter offers a preview, it is not written back to the source. Framework behavior and regressions require project tests. Specifying a runtime version is not permission to silently use an incompatible installed runtime.

## Local tools and downloads

The launcher detects installed runtimes first, honors environment overrides and uses the user-local cache when available. Use these environment variables **before** starting the lint service:

| Runtime | Recognized environment |
| --- | --- |
| JDK | `TTP_JAVAC_BIN`, `JAVA_HOME`, `PATH` |
| .NET | `TTP_DOTNET_BIN`, `DOTNET_ROOT`, `PATH` |
| Python | `TTP_PYTHON_BIN`, `VIRTUAL_ENV`, `PATH` |
| Node.js | `TTP_NODE_BIN`, `NODE_HOME`, `PATH` |
| Go | `TTP_GO_BIN`, `GOROOT`, `PATH` |
| User cache override | `TTP_LINT_CACHE` |

If tooling is missing, the form offers **Download required local tools and run**. Clicking it is separate from ordinary lint. Windows portable SDK/runtime downloads use upstream release catalogs and published checksums; npm and Python lint packages are installed from their upstream registries into local cache, without passing the snippet. Nothing is deployed per-language to Cloudflare. On macOS and Linux, point the form at installed runtimes; pinned formatter packages may still be installed locally when supported. Some runtime/architecture pairs may be unavailable upstream, in which case the app reports the missing tool rather than substituting a different version.

## Project profiles to build on top of this

- **React and Angular:** JSX/TSX lint now covers syntax only. React component rendering and Angular template checks need the target project's dependencies and compiler. Use the TypeScript project module and the project's approved npm test/build scripts; add browser or component tests for real behavior.
- **Maven, Spring Boot, Hibernate/JPA and Thymeleaf:** use the Java module for build/test evidence, the owned Spring Boot app in the Docker capsule for API/form contracts, and disposable PostgreSQL for persistence evidence. Add framework-specific fixtures for template rendering, binding, transactions and schema assertions. A dependency existing in a POM is not a passing integration test.
- **SQL and prepared statements:** keep dialect parsing separate from testing the application's parameter binding against disposable PostgreSQL. Verify both expected returned data and unchanged state after ordinary invalid input. Never run a pasted SQL snippet against an existing database.
- **Bootstrap, Sass and Less:** CSS syntax and SCSS/Less parsing do not establish that Bootstrap components render correctly or that imports compile. Use a reviewed project build and scoped browser tests for that.

Public examples are the small JavaScript lint demo and the Java/Spring Boot example app. Project sources and downloaded toolchains belong on the user's machine, not on the public site.
