@echo off
rem Starts the hosted dashboard locally for development.
rem Set TESTTHISPUPPY_HOSTED_ADMIN_TOKEN and TESTTHISPUPPY_HOSTED_RUNNER_TOKEN first.
mvn -q -f "%~dp0puppy\pom.xml" exec:java -Dexec.args="hosted"
