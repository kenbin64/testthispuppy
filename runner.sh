#!/bin/sh
# Connect this computer to a hosted TestThisPuppy dashboard.
# Set TESTTHISPUPPY_HOSTED_URL, TESTTHISPUPPY_HOSTED_RUNNER_TOKEN and TESTTHISPUPPY_HOSTED_JOB_KEY first.
exec mvn -q -f "$(dirname "$0")/puppy/pom.xml" exec:java -Dexec.args="runner $*"
