# Open-source testing engines and licenses

TestThisPuppy orchestrates established open-source testing tools rather than asking an AI model to decide pass or fail. These are the direct engines and adapters identified in the released source at commit 6c62830 and the corresponding Lite site assets. They are not all bundled: some run from a local installation or are obtained separately. Each component retains its upstream license and applicable notices.

## Integrated engines

| Component | Version / source | License | Role |
|---|---|---|---|
| [JUnit Jupiter](https://github.com/junit-team/junit-framework/blob/main/LICENSE.md) | 5.11.4 | EPL-2.0 | Java unit tests |
| [Maven Surefire](https://github.com/apache/maven-surefire/blob/master/LICENSE) | 3.5.2 (engine POM) | Apache-2.0 | Native Java test runner and XML evidence |
| [Selenium](https://github.com/SeleniumHQ/selenium/blob/trunk/LICENSE) | Java 4.27.0 | Apache-2.0 | Real browser automation and DOM assertions |
| [Testcontainers for Java](https://github.com/testcontainers/testcontainers-java/blob/main/LICENSE) | 1.21.4 | MIT | Disposable local integration environments |
| [PMD](https://github.com/pmd/pmd/blob/main/LICENSE) | 7.29.0 | BSD-style (three-clause); portions Apache-2.0 | Java and JavaScript static analysis |
| [SpotBugs](https://github.com/spotbugs/spotbugs/blob/master/LICENSE) | 4.10.5 | LGPL-2.1 | Java bytecode analysis |
| [SpotBugs Maven plugin](https://github.com/spotbugs/spotbugs-maven-plugin) | 4.10.5.0 | Apache-2.0 | Invokes SpotBugs on Maven builds |
| [Find Security Bugs](https://github.com/find-sec-bugs/find-sec-bugs/blob/master/LICENSE) | 1.14.0 | LGPL-3.0 | SpotBugs security rules |
| [PIT](https://github.com/hcoles/pitest/blob/master/LICENSE.txt) / [JUnit 5 plugin](https://github.com/pitest/pitest-junit5-plugin) | 1.30.1 / 1.2.3 | Apache-2.0 | Mutation testing, when configured |
| [OSV-Scanner](https://github.com/google/osv-scanner/blob/main/LICENSE) | 2.7.1 | Apache-2.0 | Optional known-vulnerability scan; Docker and advisory access required |
| [ESLint](https://github.com/eslint/eslint) | 10.14.0 desktop; 10.15.0 Lite asset metadata | MIT | JavaScript linting |
| [Stylelint](https://github.com/stylelint/stylelint/blob/main/LICENSE) | 17.16.0 desktop | MIT | CSS linting |
| [CSSTree Validator](https://github.com/csstree/validator) | 4.0.1 Lite | MIT | CSS syntax/property validation |
| [ESLint Browserify](https://github.com/UziTech/eslint-linter-browserify) | Lite browser bundle | MIT | Browser-compatible ESLint packaging |

## Project-native runners, not bundled frameworks

TestThisPuppy can run the reviewed project's configured native test commands and parse supported native evidence. The project's own dependency versions and licenses apply.

| Runner / framework | License | Scope |
|---|---|---|
| [Node.js node:test](https://github.com/nodejs/node/blob/main/LICENSE) | MIT; Node distribution has additional notices | Native Node runner |
| [pytest](https://github.com/pytest-dev/pytest/blob/main/LICENSE) | MIT | Python tests and XML reports |
| [Python unittest](https://github.com/python/cpython/blob/main/LICENSE) | PSF license | Python standard library test runner |
| [Vitest](https://github.com/vitest-dev/vitest/blob/main/LICENSE) | MIT | Project-local JavaScript/TypeScript tests |
| [.NET VSTest](https://github.com/microsoft/vstest/blob/main/LICENSE) | MIT | Project-configured dotnet test |
| [NUnit](https://github.com/nunit/nunit/blob/main/LICENSE.txt), [MSTest](https://github.com/microsoft/testfx/blob/main/LICENSE), [xUnit.net](https://github.com/xunit/xunit/blob/main/LICENSE) | MIT, MIT, Apache-2.0 respectively | Examples of project-selected .NET frameworks; not bundled |
| [Jest](https://github.com/jestjs/jest/blob/main/LICENSE), [Karma](https://github.com/karma-runner/karma), [Jasmine](https://github.com/jasmine/jasmine) | MIT | Project-configured tools/profile metadata; not individually bundled or guaranteed tested |

Native runners may be unavailable, skipped, misconfigured or unverified; such outcomes are not passes.

## Supporting infrastructure, not testing engines

| Component | License / terms | Role |
|---|---|---|
| [PostgreSQL](https://www.postgresql.org/about/licence/) | PostgreSQL License | Disposable real database for integration tests |
| [PostgreSQL JDBC](https://github.com/pgjdbc/pgjdbc/blob/master/LICENSE) (42.7.12) | BSD-2-Clause | Database connectivity |
| [H2](https://www.h2database.com/html/license.html) (2.3.232) | MPL-2.0 or EPL-1.0 | Local persistence |
| [Docker Engine / Moby](https://github.com/moby/moby/blob/master/LICENSE) | Apache-2.0 | Container runtime |
| [Docker Desktop](https://docs.docker.com/subscription-billing/desktop-license/) | Separate commercial terms may apply | Optional desktop container environment |

SonarQube Community and OWASP ZAP were benchmark comparison tools, not integrated TestThisPuppy engines. Optional AI explanations are not part of deterministic verdicts; separately supplied AI services and infrastructure may have costs. Operating systems and browsers retain their own terms.

This inventory identifies direct tools and their upstream licenses. It is not a complete transitive-dependency SBOM or legal compliance opinion. Redistributed components must retain required upstream copyright, license and other notices; linking to an upstream license does not replace a required notice. Lite includes vendor license files, and the exact third-party notices for any distributed bundle should be reviewed separately.

Suggested public credit: **Testing by TestThisPuppy (https://testthispuppy.com)**. This is appreciated, not an additional condition of the MIT license.