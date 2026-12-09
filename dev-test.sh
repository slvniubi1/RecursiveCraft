#!/usr/bin/env bash
#
# 一键：构建 + 带 Refined Storage 跑服务端自检。验收口径与 CI 一致。
#
# Refined Storage 由 Gradle 从 Modrinth Maven 拉取（见 build.gradle），
# 不需要手动放 jar，runServer 会自动把它加进运行环境。
#
# 用法：./dev-test.sh
#
# 可选环境变量：
#   RCC_JAVA_HOME    JDK 21 路径（不设置时使用 JAVA_HOME）
#   RCC_GRADLE_HOME  自定义 GRADLE_USER_HOME
#   RCC_OFFLINE      非空时给 Gradle 加 --offline
#   RCC_TIMEOUT      服务端运行秒数，默认 180
#
set -uo pipefail

cd "$(dirname "$0")" || exit 1

# 必须显式指向 JDK 21：外层 shell 的 JAVA_HOME 可能指向旧版本，
# Gradle 的 toolchain 找不到 21 就会直接失败。
JDK_HOME="${RCC_JAVA_HOME:-${JAVA_HOME:-}}"
if [[ -z "$JDK_HOME" || ! -x "$JDK_HOME/bin/javac" ]]; then
  echo "[dev] FATAL: JDK 21 not found. Set RCC_JAVA_HOME (or JAVA_HOME) to a JDK 21 installation." >&2
  exit 1
fi
export JAVA_HOME="$JDK_HOME"

if [[ -n "${RCC_GRADLE_HOME:-}" ]]; then
  export GRADLE_USER_HOME="$RCC_GRADLE_HOME"
fi
OFFLINE_FLAG="${RCC_OFFLINE:+--offline}"

# 服务端自检需要 timeout（macOS 上由 coreutils 提供 gtimeout）
TIMEOUT_BIN="$(command -v timeout || command -v gtimeout || true)"
if [[ -z "$TIMEOUT_BIN" ]]; then
  echo "[dev] FATAL: 'timeout' not found (on macOS: brew install coreutils)." >&2
  exit 1
fi

# 服务端首次启动需要接受 Mojang EULA，这里不替你同意
mkdir -p run-server
if [[ ! -f run-server/eula.txt ]]; then
  echo "[dev] FATAL: run-server/eula.txt is missing." >&2
  echo "[dev] Read https://aka.ms/MinecraftEULA and, if you agree, run:" >&2
  echo "[dev]   echo eula=true > run-server/eula.txt" >&2
  exit 1
fi

LOG_DIR="$(mktemp -d)"
BUILD_LOG="$LOG_DIR/build.log"
RUN_LOG="$LOG_DIR/run.log"

echo "[dev] build"
if ! ./gradlew build $OFFLINE_FLAG -q > "$BUILD_LOG" 2>&1; then
  echo "[dev] BUILD FAILED (log: $BUILD_LOG)" >&2
  grep -nE "error:|FAILURE|Caused by|Could not resolve" "$BUILD_LOG" | head -30 >&2
  exit 1
fi

JAR=$(ls -1 build/libs/RecursiveCraft-*.jar 2>/dev/null | sort -V | tail -1)
echo "[dev] built: $JAR"

echo "[dev] run server with Refined Storage (timeout ${RCC_TIMEOUT:-180}s)"
rm -f run-server/logs/latest.log
"$TIMEOUT_BIN" "${RCC_TIMEOUT:-180}" ./gradlew --no-daemon runServer $OFFLINE_FLAG > "$RUN_LOG" 2>&1
status=$?

# 服务端会一直运行，被 timeout 停掉（退出码 124）是预期行为
if [[ "$status" -ne 0 && "$status" -ne 124 ]]; then
  echo "[dev] FATAL: server launch failed with exit code $status (log: $RUN_LOG)" >&2
  grep -nE "Could not resolve|NoClassDefFoundError|ZipException|Failed to create mod" "$RUN_LOG" | head -10 >&2
  exit 1
fi

echo "[dev] --- RCC output ---"
grep -E "Recursive Craft [0-9]|\[RCC\]" "$RUN_LOG" || echo "[dev] no RCC lines found"

if ! grep -q '\[RCC\] selftest done' "$RUN_LOG"; then
  echo "[dev] FAIL: self-tests did not reach completion (log: $RUN_LOG)" >&2
  exit 1
fi

if grep -E '\[RCC\].*(MISMATCH|selftest failed|RS selftest skipped)' "$RUN_LOG" >&2; then
  echo "[dev] FAIL: one or more self-tests failed, or Refined Storage was unavailable (log: $RUN_LOG)" >&2
  exit 1
fi

echo "[dev] OK: all self-tests passed"
