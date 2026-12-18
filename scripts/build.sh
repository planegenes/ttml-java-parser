#!/usr/bin/env bash
# 编译主源码（无构建工具）。用法: bash scripts/build.sh
set -euo pipefail
cd "$(dirname "$0")/.."

rm -rf build
mkdir -p build

# -encoding UTF-8 必须显式指定：源码含中文注释，Windows 默认 GBK 会直接失败
mapfile -t SOURCES < <(find src -name '*.java' -print | sort)
echo "[build] ${#SOURCES[@]} 个源文件"
javac -J-Duser.language=en -J-Duser.country=US -encoding UTF-8 --release 17 -Xlint:all -d build "${SOURCES[@]}"
echo "[build] -> build/"