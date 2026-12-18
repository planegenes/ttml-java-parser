#!/usr/bin/env bash
# 产出可选的 jar（分发主路径是 git submodule 源码，jar 只是便利）。
# 用法: bash scripts/package.sh        # 版本取 git tag，退化为 0.0.0-dev
#      LYRIC_VERSION=1.5.2 bash scripts/package.sh
set -euo pipefail
cd "$(dirname "$0")/.."

bash scripts/build.sh

# Git Bash 下 javapath 里可能只有 java/javac，jar 需要从 JAVA_HOME 找
JAR_BIN="$(command -v jar || true)"
if [ -z "${JAR_BIN}" ] && [ -n "${JAVA_HOME:-}" ]; then
  JAR_BIN="${JAVA_HOME}/bin/jar"
fi
if [ ! -e "${JAR_BIN:-/nonexistent}" ]; then
  echo "[package] 找不到 jar 工具：请设置 JAVA_HOME 或把 JDK 的 bin 加入 PATH" >&2
  exit 1
fi

VER="${LYRIC_VERSION:-$(git describe --tags --always 2>/dev/null || echo 0.0.0-dev)}"
mkdir -p dist

cat > dist/MANIFEST.MF <<'EOF'
Manifest-Version: 1.0
Automatic-Module-Name: io.github.planegenes.lyric
EOF

"${JAR_BIN}" --create --file "dist/lyric-${VER}.jar" --manifest dist/MANIFEST.MF -C build .
echo "[package] dist/lyric-${VER}.jar"