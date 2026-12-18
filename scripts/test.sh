#!/usr/bin/env bash
# 编译 + 跑测试。用法: bash scripts/test.sh [samplesDir]
set -euo pipefail
cd "$(dirname "$0")/.."

bash scripts/build.sh

rm -rf build-test
mkdir -p build-test

mapfile -t TESTS < <(find test -name '*.java' -print | sort)
echo "[test] ${#TESTS[@]} 个测试源文件"
javac -J-Duser.language=en -J-Duser.country=US -encoding UTF-8 --release 17 -Xlint:all -d build-test -cp build "${TESTS[@]}"

# 主源与测试源分目录编译，classpath 分隔符按平台切换
case "$(uname -s)" in
  MINGW* | MSYS* | CYGWIN*) SEP=';' ;;
  *) SEP=':' ;;
esac

java -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -cp "build${SEP}build-test" io.github.planegenes.lyric.TestRunner "${@:-samples}"