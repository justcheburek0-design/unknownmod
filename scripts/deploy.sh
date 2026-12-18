#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAR="$ROOT/build/libs/unknownmod-4.3.jar"
HOST="${UNKNOWNMOD_DEPLOY_HOST:-de}"
REMOTE_JAR="${UNKNOWNMOD_REMOTE_JAR:-/home/minecraft/server/mods/unknownmod-4.3.jar}"
JAVA_HOME="${JAVA_HOME:-/opt/jdk-25.0.3}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

cd "$ROOT"
./gradlew clean build
[[ -f "$JAR" ]]
scp "$JAR" "$HOST:$REMOTE_JAR"
ssh "$HOST" 'systemctl restart minecraft.service'
for attempt in $(seq 1 30); do
    if ssh "$HOST" 'test "$(systemctl is-active minecraft.service)" = active && journalctl -u minecraft.service --since "5 minutes ago" --no-pager | grep -Fq "Done ("'; then
        printf 'UnknownMod deployed and healthy: %s\n' "$JAR"
        exit 0
    fi
    sleep 2
done
ssh "$HOST" 'systemctl status minecraft.service --no-pager; journalctl -u minecraft.service --since "5 minutes ago" --no-pager | tail -100' >&2
exit 1
