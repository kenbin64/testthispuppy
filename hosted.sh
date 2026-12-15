#!/bin/sh
# Run the hosted relay locally for development. Set the admin and runner tokens first.
exec mvn -q -f "$(dirname "$0")/puppy/pom.xml" exec:java -Dexec.args="hosted"
