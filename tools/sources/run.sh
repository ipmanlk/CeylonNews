#!/usr/bin/env bash
# Runs the source tools from any checkout, building the classes only when they are stale.
# SOURCES_CORPUS names the shared pages folder (default: this checkout's corpus).
# SOURCES_GRADLE names the command used to build (default: ./gradlew), with any extra words.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
CLASSPATH_FILE="$ROOT/tools/sources/build/source-tool/classpath.txt"
MAIN="xyz.navinda.ceylonnews.sources.tools.RecipeCommandsKt"
GRADLE="${SOURCES_GRADLE:-./gradlew --console=plain -q}"

needs_build() {
  [ -f "$CLASSPATH_FILE" ] || return 0
  local newer
  newer="$(find \
    "$ROOT/tools/sources/src" \
    "$ROOT/core/ingest/src" \
    "$ROOT/buildSrc/src" \
    "$ROOT/build-logic/src" \
    "$ROOT/tools/sources/build.gradle.kts" \
    "$ROOT/core/ingest/build.gradle.kts" \
    "$ROOT/gradle/libs.versions.toml" \
    -newer "$CLASSPATH_FILE" -print -quit 2>/dev/null || true)"
  [ -n "$newer" ]
}

if needs_build; then
  read -r -a GRADLE_COMMAND <<< "$GRADLE"
  echo "building the source tools with $GRADLE" >&2
  build_status=0
  build_output="$(cd "$ROOT" && "${GRADLE_COMMAND[@]}" :tools:sources:sourceToolClasspath 2>&1)" ||
    build_status=$?
  if [ "$build_status" -ne 0 ]; then
    printf '%s\n' "$build_output" >&2
    echo "the source tools did not build (exit $build_status)" >&2
    exit "$build_status"
  fi
fi

exec java -Xmx512m -XX:ActiveProcessorCount=2 -cp "$(cat "$CLASSPATH_FILE")" "$MAIN" --root "$ROOT" "$@"
