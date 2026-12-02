#!/bin/sh
# Live test against a real OpenSSH server holding the fixture /config tree. Run from the
# repository root, after python build/build.py. Needs Docker; pulls alpine:3.20, groovy:4-jdk17
# and JSch (through Grape, from Maven Central).
#
# Runs tests/live.groovy with the maintained JSch fork (com.github.mwiede, which newer Collectors
# are expected to carry) and with the legacy com.jcraft 0.1.55. Which one a given Collector ships
# is not documented. The legacy one may fail the handshake against this current OpenSSH; TMOS
# 17.5's older sshd is what counts, so its result is reported, not failed on.
#
# The containers are removed at the end, pass or fail.
compose="docker compose -f tests/docker-compose.yml --profile live"
status=0

cleanup() { $compose down -v > /dev/null 2>&1; }
trap cleanup EXIT

cleanup    # containers a killed run left behind
if ! $compose up -d --build --wait bigip; then
    $compose logs --tail 60 bigip
    exit 1
fi

echo "=== com.github.mwiede:jsch:0.2.20"
$compose run --rm -e JSCH=com.github.mwiede:jsch:0.2.20 live || status=1
echo "=== com.jcraft:jsch:0.1.55 (reported, not failed on)"
$compose run --rm -e JSCH=com.jcraft:jsch:0.1.55 live || echo "LEGACY JSCH: FAILED (see above)"

[ $status -eq 0 ] && echo "LIVE: ALL PASSED" || echo "LIVE: FAILURES ABOVE"
exit $status
