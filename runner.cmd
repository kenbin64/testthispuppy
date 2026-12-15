@echo off
rem Connects this computer to a hosted TestThisPuppy dashboard.
rem Set TESTTHISPUPPY_HOSTED_URL, TESTTHISPUPPY_HOSTED_RUNNER_TOKEN and TESTTHISPUPPY_HOSTED_JOB_KEY first.
mvn -q -f "%~dp0puppy\pom.xml" exec:java -Dexec.args="runner %*"
