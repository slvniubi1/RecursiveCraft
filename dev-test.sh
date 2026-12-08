#!/usr/bin/env bash
#
# 固定开发流程：构建 + 带 Refined Storage 跑服务端自检。
#
# 约定（用户指定）：本项目所有功能都依赖 RS，**不再做「无 RS 降级」测试**。
# 任何时候验证功能，都必须让 rs.jar 留在 run-server/mods/ 里。
#
# 用法：./dev-test.sh
#
set -uo pipefail

cd "$(dirname "$0")" || exit 1

# 必须显式指定 JDK 21：外层 shell 的 JAVA_HOME 可能指向 Java 20，
# Gradle 的 toolchain 找不到 21 就会直接失败。
export JAVA_HOME="${RCC_JAVA_HOME:-/root/.codebuddy/artifact/build/jdk21}"
export GRADLE_USER_HOME="${RCC_GRADLE_HOME:-/root/.codebuddy/artifact/build/gradle-home}"

if [[ ! -x "$JAVA_HOME/bin/javac" ]]; then
  echo "[dev] FATAL: JDK not found at $JAVA_HOME" >&2
  exit 1
fi

RS_LIB="libs/refinedstorage-neoforge-2.0.9.jar"
RS_MOD="run-server/mods/rs.jar"

# rs.jar 必须常驻，缺了就从 libs 补回去
if [[ ! -f "$RS_MOD" ]]; then
  if [[ -f "$RS_LIB" ]]; then
    cp "$RS_LIB" "$RS_MOD"
    echo "[dev] restored $RS_MOD from $RS_LIB"
  else
    echo "[dev] FATAL: Refined Storage jar missing ($RS_LIB)" >&2
    exit 1
  fi
fi

echo "[dev] build"
if ! gradle build --offline -q > /tmp/rcc-dev-build.log 2>&1; then
  echo "[dev] BUILD FAILED" >&2
  grep -nE "error:|FAILURE|Caused by" /tmp/rcc-dev-build.log | head -30 >&2
  exit 1
fi

JAR=$(ls -1 build/libs/RecursiveCraft-*.jar 2>/dev/null | sort -V | tail -1)
echo "[dev] built: $JAR"

echo "[dev] run server (RS loaded)"
rm -f run-server/logs/latest.log
timeout 180 gradle runServer --offline > /tmp/rcc-dev-run.log 2>&1

echo "[dev] --- RCC output ---"
grep -E "Recursive Craft [0-9]|\[RCC\]" /tmp/rcc-dev-run.log || echo "[dev] no RCC lines found"

if grep -qE "NoClassDefFoundError|ZipException|Failed to create mod" /tmp/rcc-dev-run.log; then
  echo "[dev] WARNING: load errors detected" >&2
  grep -nE "NoClassDefFoundError|ZipException|Failed to create mod" /tmp/rcc-dev-run.log | head -5 >&2
  exit 1
fi
