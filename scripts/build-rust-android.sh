#!/usr/bin/env bash
# 交叉编译 Rust 核心 → app/src/main/jniLibs/<abi>/libwebtoon_core.so
#
# 本地默认**不跑**（这个项目约定「不在本机编译，交给 CI」）；
# CI 里由 .github/workflows/ci.yml 调用。想在本机验证时才需要 NDK + cargo-ndk。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/rust"

# NDK 定位：显式变量优先，其次扫 $ANDROID_HOME/ndk/*
if [ -z "${ANDROID_NDK_HOME:-}" ] && [ -n "${ANDROID_HOME:-}" ]; then
  ANDROID_NDK_HOME="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1 || true)"
fi
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  echo "× 找不到 NDK：设 ANDROID_NDK_HOME，或让 ANDROID_HOME/ndk/* 存在" >&2
  exit 1
fi
export ANDROID_NDK_HOME

if ! command -v cargo-ndk >/dev/null; then
  echo "× 缺 cargo-ndk：cargo install cargo-ndk --locked" >&2
  exit 1
fi

TARGETS=(-t arm64-v8a -t armeabi-v7a -t x86_64)
OUT="$ROOT/app/src/main/jniLibs"

echo "==> NDK: $ANDROID_NDK_HOME"
echo "==> 目标: ${TARGETS[*]}"
rm -rf "$OUT"
cargo ndk "${TARGETS[@]}" -o "$OUT" build --release

echo "==> 产物:"
find "$OUT" -name '*.so' -print0 | xargs -0 ls -lh
