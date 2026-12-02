#!/bin/sh
# Entry point of the live container: fetch the JSch named by $JSCH (group:module:version) from
# Maven Central through Grape, then run tests/live.groovy with it on the classpath, as a
# Collector has its own JSch on the classpath.
set -e
group=${JSCH%%:*}; rest=${JSCH#*:}; module=${rest%%:*}; version=${rest#*:}
grape install "$group" "$module" "$version" > /dev/null
jar=$(find /root/.groovy/grapes -name "$module-$version.jar" | head -n 1)
[ -n "$jar" ] || { echo "JSch $JSCH not found after grape install" >&2; exit 1; }
echo "JSch: $JSCH ($jar)"
exec groovy -cp "tests:$jar" tests/live.groovy
