#!/usr/bin/env bash
# 把 release keystore 的四个值写进 GitHub 仓库 Secrets（需要 `gh auth login` 之后跑）。
#
#   ./scripts/set-github-secrets.sh \
#       --repo cute-rui/webtoon-app \
#       --keystore /root/keys/webtoon-release.jks \
#       --store-pass '<口令>' --alias webtoon --key-pass '<口令>'
#
# 只做一件事：base64 + gh secret set，不做别的。跑完在 Actions 里重跑一次构建即可。
set -euo pipefail

REPO="cute-rui/webtoon-app"
KEYSTORE=""
STORE_PASS=""
KEY_PASS=""
ALIAS="webtoon"

while [ $# -gt 0 ]; do
  case "$1" in
    --repo) REPO="$2"; shift 2 ;;
    --keystore) KEYSTORE="$2"; shift 2 ;;
    --store-pass) STORE_PASS="$2"; shift 2 ;;
    --key-pass) KEY_PASS="$2"; shift 2 ;;
    --alias) ALIAS="$2"; shift 2 ;;
    *) echo "未知参数: $1" >&2; exit 1 ;;
  esac
done

[ -f "$KEYSTORE" ] || { echo "找不到 keystore：$KEYSTORE" >&2; exit 1; }
command -v gh >/dev/null || { echo "需要 GitHub CLI（gh）" >&2; exit 1; }
gh auth status >/dev/null 2>&1 || { echo "先跑 gh auth login" >&2; exit 1; }
[ -n "$STORE_PASS" ] || { echo "缺 --store-pass" >&2; exit 1; }
[ -n "$KEY_PASS" ] || KEY_PASS="$STORE_PASS"

echo "==> KEYSTORE_BASE64 → $REPO"
base64 -w0 "$KEYSTORE" | gh secret set KEYSTORE_BASE64 --repo "$REPO" --body -
echo "==> KEYSTORE_PASSWORD"
gh secret set KEYSTORE_PASSWORD --repo "$REPO" --body "$STORE_PASS"
echo "==> KEY_PASSWORD"
gh secret set KEY_PASSWORD --repo "$REPO" --body "$KEY_PASS"
echo "==> KEY_ALIAS"
gh secret set KEY_ALIAS --repo "$REPO" --body "$ALIAS"

echo "完成。之后每次构建都会用这把证书；再打一个 tag 验证签名即可。"
