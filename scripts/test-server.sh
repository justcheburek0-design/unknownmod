#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAVA_HOME="${JAVA_HOME:-/opt/jdk-25.0.3}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
cd "$ROOT"
mkdir -p run
printf 'eula=true\n' > run/eula.txt
cat > run/server.properties <<'EOF'
online-mode=false
server-port=0
motd=UnknownMod integration test
max-players=2
EOF
rm -f run/logs/latest.log
set +e
timeout 180s ./gradlew runServer --no-daemon > /tmp/unknownmod-server-test.log 2>&1
rc=$?
set -e
if [[ $rc -ne 0 && $rc -ne 124 ]]; then
    cat /tmp/unknownmod-server-test.log >&2
    exit "$rc"
fi
log="run/logs/latest.log"
[[ -f "$log" ]]
grep -Fq 'Unknown Mod is initializing!' "$log"
grep -Fq 'Done (' "$log"
if grep -Eiq 'mixin.*(failed|error)|failed to load persistent identities|failed to load config' "$log"; then
    grep -Ei 'mixin.*(failed|error)|failed to load persistent identities|failed to load config' "$log" >&2
    exit 1
fi
printf 'Server integration smoke test passed\n'
