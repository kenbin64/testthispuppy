# Code fix list

Source: C:\projects\testthispuppy\demo-app  
Checks: syntax, structure, bugs, practices, security, libraries, css (standard)  
Found: 46 issue(s)

How to use this list: fix each item at its file and line without changing what the code does, most serious first, then run TestThisPuppy again (its tests and the test-the-tests check show whether behaviour changed). An item that is right as it stands can be left, with a comment saying why.

## pom.xml

- **whole file**, high, libraries: VulnerableLibrary. org.apache.tomcat.embed:tomcat-embed-core 10.1.41: 29 known vulnerabilities (CVE-2025-55668, CVE-2025-53506, CVE-2025-49124, CVE-2026-24880, CVE-2026-43515, CVE-2026-43513 and 23 more)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-23hv-mwm6-g8jf))
- **whole file**, high, libraries: VulnerableLibrary. org.springframework:spring-webmvc 6.2.7: 14 known vulnerabilities (CVE-2026-41845, CVE-2026-22737, CVE-2026-22735, CVE-2026-22745, CVE-2026-41843, CVE-2026-41846 and 8 more)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-3chg-m5w7-qfv5))
- **whole file**, high, libraries: VulnerableLibrary. org.thymeleaf:thymeleaf 3.1.3.RELEASE: 3 known vulnerabilities (CVE-2026-41901, CVE-2026-40477, CVE-2026-40478)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-c9ph-gxww-7744))
- **whole file**, high, libraries: VulnerableLibrary. org.thymeleaf:thymeleaf-spring6 3.1.3.RELEASE: 3 known vulnerabilities (CVE-2026-41901, CVE-2026-40477, CVE-2026-40478)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-c9ph-gxww-7744))
- **whole file**, medium-high, libraries: VulnerableLibrary. org.postgresql:postgresql 42.7.5: 3 known vulnerabilities (CVE-2026-42198, CVE-2025-49146, CVE-2026-54291)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-98qh-xjc8-98pq))
- **whole file**, medium-high, libraries: VulnerableLibrary. com.fasterxml.jackson.core:jackson-core 2.19.0: 4 known vulnerabilities (CVE-2026-18401, CVE-2026-89425, CVE-2026-89407, CVE-2026-68494)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-72hv-8253-57qq))
- **whole file**, medium-high, libraries: VulnerableLibrary. com.fasterxml.jackson.core:jackson-databind 2.19.0: 12 known vulnerabilities (CVE-2026-59888, CVE-2026-59889, CVE-2026-54515, CVE-2026-91777, CVE-2026-83557, CVE-2026-54514 and 6 more)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-3pjw-73gf-8qr5))
- **whole file**, medium-high, libraries: VulnerableLibrary. org.assertj:assertj-core 3.27.3: 1 known vulnerability (CVE-2026-24400)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-rqfh-9r24-8c9r))
- **whole file**, medium-high, libraries: VulnerableLibrary. org.springframework.boot:spring-boot 3.5.0: 1 known vulnerability (CVE-2026-40973)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-wwpq-f5c3-7hvx))
- **whole file**, medium-high, libraries: VulnerableLibrary. org.springframework.data:spring-data-commons 3.5.0: 4 known vulnerabilities (CVE-2026-41721, CVE-2026-41711, CVE-2026-41695, CVE-2026-41716)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-5m4m-73w9-8433))
- **whole file**, medium-high, libraries: VulnerableLibrary. org.springframework:spring-core 6.2.7: 2 known vulnerabilities (CVE-2026-41848, CVE-2025-41249)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-659m-px2c-25wj))
- **whole file**, medium-high, libraries: VulnerableLibrary. org.springframework:spring-expression 6.2.7: 3 known vulnerabilities (CVE-2026-41852, CVE-2026-41850, CVE-2026-41851)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-9f52-rjqv-25qv))
- **whole file**, medium, libraries: VulnerableLibrary. ch.qos.logback:logback-core 1.5.18: 4 known vulnerabilities (CVE-2025-11226, CVE-2026-10532, CVE-2026-9828, CVE-2026-1225)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-25qh-j22f-pwp8))
- **whole file**, medium, libraries: VulnerableLibrary. org.apache.logging.log4j:log4j-api 2.24.3: 1 known vulnerability (CVE-2026-49844)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-qv9r-c865-cp47))
- **whole file**, medium, libraries: VulnerableLibrary. org.springframework.boot:spring-boot-autoconfigure 3.5.0: 1 known vulnerability (CVE-2026-41001)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-ggg2-9786-hwc8))
- **whole file**, medium, libraries: VulnerableLibrary. org.springframework:spring-web 6.2.7: 2 known vulnerabilities (CVE-2025-41234, CVE-2026-41854)
  - Why: A library with known vulnerabilities can let an attacker in through code you did not write; upgrade it to a fixed version. ([rule](https://osv.dev/GHSA-6r3c-xf4w-jxjm))

## src/main/java/com/testthispuppy/demo/ApiController.java

- **line 27**, medium, security: ENTITY_LEAK. Unexpected property could be leaked because a persistence class is directly exposed to the client
  - Why: Unexpected property leak (SpotBugs) ([rule](https://spotbugs.readthedocs.io/en/latest/bugDescriptions.html#entity-leak))
- **line 32**, medium, security: ENTITY_LEAK. Unexpected property could be leaked because a persistence class is directly exposed to the client
  - Why: Unexpected property leak (SpotBugs) ([rule](https://spotbugs.readthedocs.io/en/latest/bugDescriptions.html#entity-leak))
- **line 37**, medium, security: ENTITY_LEAK. Unexpected property could be leaked because a persistence class is directly exposed to the client
  - Why: Unexpected property leak (SpotBugs) ([rule](https://spotbugs.readthedocs.io/en/latest/bugDescriptions.html#entity-leak))
- **line 37**, medium, security: ENTITY_MASS_ASSIGNMENT. Persistent objects as MVC parameter could allow attacker to set fields that the developer never intended to be set via request parameters.
  - Why: Mass assignment (SpotBugs) ([rule](https://spotbugs.readthedocs.io/en/latest/bugDescriptions.html#entity-mass-assignment))
- **line 47**, medium, security: ENTITY_LEAK. Unexpected property could be leaked because a persistence class is directly exposed to the client
  - Why: Unexpected property leak (SpotBugs) ([rule](https://spotbugs.readthedocs.io/en/latest/bugDescriptions.html#entity-leak))

## src/main/java/com/testthispuppy/demo/Customer.java

- **line 12**, medium, structure: DataClass. The class 'Customer' is suspected to be a Data Class (WOC=0.000%, NOPA=0, NOAM=8, WMC=8)
  - Why: Data Classes are simple data holders, which reveal most of their state, and without complex functionality. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_design.html#dataclass))

## src/main/java/com/testthispuppy/demo/PageController.java

- **line 78**, medium, bugs: AvoidLiteralsInIfCondition. Avoid using literals such as 1 in if statements
  - Why: Avoid using hard-coded literals in conditional statements. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidliteralsinifcondition))

## src/main/java/com/testthispuppy/demo/PurchaseOrder.java

- **line 14**, medium, structure: DataClass. The class 'PurchaseOrder' is suspected to be a Data Class (WOC=0.000%, NOPA=0, NOAM=10, WMC=10)
  - Why: Data Classes are simple data holders, which reveal most of their state, and without complex functionality. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_design.html#dataclass))
- **line 22**, medium, structure: ImmutableField. Field 'status' may be declared final
  - Why: Reports non-final fields whose value never changes once object initialization ends, and hence may be marked final. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_design.html#immutablefield))

## src/test/java/com/testthispuppy/demo/ApiControllerTest.java

- **line 36**, medium, bugs: UseLocaleWithCaseConversions. When doing a String.toLowerCase()/toUpperCase() call, use a Locale
  - Why: When doing `String::toLowerCase()/toUpperCase()` conversions, use an explicit locale argument to specify the case transformation rules. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#uselocalewithcaseconversions))
- **line 41**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))
- **line 42**, medium, bugs: AvoidDuplicateLiterals. The String literal "Lorem" appears 4 times in this file; the first occurrence is on line 42
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 43**, medium, bugs: AvoidDuplicateLiterals. The String literal "/api/customers" appears 6 times in this file; the first occurrence is on line 43
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 48**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))
- **line 59**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))
- **line 71**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))
- **line 76**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))

## src/test/java/com/testthispuppy/demo/ObjectsTest.java

- **line 13**, medium, practices: UnitTestContainsTooManyAsserts. Unit tests should not contain more than 1 assert(s).
  - Why: Unit tests should not contain too many asserts. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestcontainstoomanyasserts))
- **line 25**, medium, practices: UnitTestContainsTooManyAsserts. Unit tests should not contain more than 1 assert(s).
  - Why: Unit tests should not contain too many asserts. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestcontainstoomanyasserts))

## src/test/java/com/testthispuppy/demo/PageControllerTest.java

- **line 38**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))
- **line 44**, medium, practices: UnitTestContainsTooManyAsserts. Unit tests should not contain more than 1 assert(s).
  - Why: Unit tests should not contain too many asserts. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestcontainstoomanyasserts))
- **line 76**, medium, bugs: AvoidDuplicateLiterals. The String literal "/orders" appears 5 times in this file; the first occurrence is on line 76
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 76**, medium, bugs: AvoidDuplicateLiterals. The String literal "customerId" appears 5 times in this file; the first occurrence is on line 76
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 76**, medium, bugs: AvoidDuplicateLiterals. The String literal "product" appears 5 times in this file; the first occurrence is on line 76
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 76**, medium, bugs: AvoidDuplicateLiterals. The String literal "Dolor" appears 4 times in this file; the first occurrence is on line 76
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 77**, medium, bugs: AvoidDuplicateLiterals. The String literal "quantity" appears 5 times in this file; the first occurrence is on line 77
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 77**, medium, bugs: AvoidDuplicateLiterals. The String literal "orderDate" appears 5 times in this file; the first occurrence is on line 77
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 77**, medium, bugs: AvoidDuplicateLiterals. The String literal "2026-11-16" appears 5 times in this file; the first occurrence is on line 77
  - Why: Code containing duplicate String literals can usually be improved by declaring the String as a constant field. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_errorprone.html#avoidduplicateliterals))
- **line 101**, medium, practices: UnitTestContainsTooManyAsserts. Unit tests should not contain more than 1 assert(s).
  - Why: Unit tests should not contain too many asserts. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestcontainstoomanyasserts))
- **line 118**, medium, practices: UnitTestShouldIncludeAssert. This unit test should include assert() or fail()
  - Why: Unit tests should include at least one assertion. ([rule](https://docs.pmd-code.org/pmd-doc-7.29.0/pmd_rules_java_bestpractices.html#unittestshouldincludeassert))
