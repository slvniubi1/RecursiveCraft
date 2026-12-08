#!/usr/bin/env bash
#
# 固定开发流程：构建 + 带 Refined Storage 跑服务端自检。
#
# 约定（用户指定）：本项目所有功能都依赖 RS，**不再做「无 RS 降级」测试**。
# 任何时候验证功能，都必须让 rs.jar 留在 run-server/mods/ 里。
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

RS_LIB="libs/refinedstorage-neoforge-2.0.9.jar"
RS_MOD="run-server/mods/rs.jar"

mkdir -p run-server/mods

# 服务端首次启动需要接受 Mojang EULA，这里不替你同意
if [[ ! -f run-server/eula.txt ]]; then
  echo "[dev] FATAL: run-server/eula.txt is missing." >&2
  echo "[dev] Read https://aka.ms/MinecraftEULA and, if you agree, run:" >&2
  echo "[dev]   echo eula=true > run-server/eula.txt" >&2
  exit 1
fi

# rs.jar 必须常驻，缺了就从 libs 补回去
if [[ ! -f "$RS_MOD" ]]; then
  if [[ -f "$RS_LIB" ]]; then
    cp "$RS_LIB" "$RS_MOD"
    echo "[dev] restored $RS_MOD from $RS_LIB"
  else
    echo "[dev] FATAL: Refined Storage jar missing ($RS_LIB). See libs/README.md" >&2
    exit 1
  fi
fi

echo "[dev] build"
if ! ./gradlew build $OFFLINE_FLAG -q > /tmp/rcc-dev-build.log 2>&1; then
  echo "[dev] BUILD FAILED" >&2
  grep -nE "error:|FAILURE|Caused by|Missing" /tmp/rcc-dev-build.log | head -30 >&2
  exit 1
fi

JAR=$(ls -1 build/libs/RecursiveCraft-*.jar 2>/dev/null | sort -V | tail -1)
echo "[dev] built: $JAR"

echo "[dev] run server (RS loaded)"
rm -f run-server/logs/latest.log
"$TIMEOUT_BIN" "${RCC_TIMEOUT:-180}" ./gradlew runServer $OFFLINE_FLAG > /tmp/rcc-dev-run.log 2>&1

echo "[dev] --- RCC output ---"
grep -E "Recursive Craft [0-9]|\[RCC\]" /tmp/rcc-dev-run.log || echo "[dev] no RCC lines found"

if grep -qE "NoClassDefFoundError|ZipException|Failed to create mod" /tmp/rcc-dev-run.log; then
  echo "[dev] WARNING: load errors detected" >&2
  grep -nE "NoClassDefFoundError|ZipException|Failed to create mod" /tmp/rcc-dev-run.log | head -5 >&2
  exit 1
fi
