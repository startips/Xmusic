#!/usr/bin/env bash
set -euo pipefail

APP_PATH=""
OUT_DMG=""
SIGN_IDENTITY="-"
ENTITLEMENTS=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --app) APP_PATH="$2"; shift 2 ;;
    --out) OUT_DMG="$2"; shift 2 ;;
    --identity) SIGN_IDENTITY="$2"; shift 2 ;;
    --entitlements) ENTITLEMENTS="$2"; shift 2 ;;
    *) echo "Unknown arg: $1" >&2; exit 2 ;;
  esac
done

if [[ -z "$APP_PATH" || -z "$OUT_DMG" ]]; then
  echo "Usage: $0 --app <Xmusic.app> --out <output.dmg> [--identity <id>] [--entitlements <file>]" >&2
  exit 2
fi

if [[ ! -d "$APP_PATH" ]]; then
  echo "App bundle not found: $APP_PATH" >&2
  exit 1
fi

sign_item() {
  local target="$1"
  local extra_ent="${2:-}"
  local args=(--force --sign "$SIGN_IDENTITY")
  if [[ "$SIGN_IDENTITY" != "-" ]]; then
    args+=(--options runtime --timestamp)
  fi
  if [[ -n "$extra_ent" && -f "$extra_ent" ]]; then
    args+=(--entitlements "$extra_ent")
  fi
  codesign "${args[@]}" "$target"
}

echo "==> Inside-out signing (identity: $SIGN_IDENTITY) — never using --deep"
# 1. Sign nested binaries, dylibs, XPC services, frameworks, and helpers from deepest path outward
for subdir in "Contents/Frameworks" "Contents/PlugIns" "Contents/XPCServices" "Contents/Library/LoginItems"; do
  if [[ -d "$APP_PATH/$subdir" ]]; then
    while IFS= read -r item; do
      [[ -n "$item" ]] && sign_item "$item"
    done < <(find "$APP_PATH/$subdir" -depth \( -name "*.dylib" -o -name "*.framework" -o -name "*.xpc" -o -name "*.appex" -o -name "*.app" \))
  fi
done

# 2. Sign outer .app bundle last
sign_item "$APP_PATH" "$ENTITLEMENTS"
codesign --verify --verbose=2 "$APP_PATH"

STAGE_DIR="$(mktemp -d)"
trap 'rm -rf "$STAGE_DIR"' EXIT

cp -R "$APP_PATH" "$STAGE_DIR/"
ln -s /Applications "$STAGE_DIR/Applications"

mkdir -p "$(dirname "$OUT_DMG")"
rm -f "$OUT_DMG"

echo "==> Creating compressed UDZO DMG at $OUT_DMG"
hdiutil create \
  -volname "Xmusic" \
  -srcfolder "$STAGE_DIR" \
  -ov \
  -format UDZO \
  -imagekey zlib-level=9 \
  "$OUT_DMG"

if [[ "$SIGN_IDENTITY" != "-" ]]; then
  codesign --force --sign "$SIGN_IDENTITY" --timestamp "$OUT_DMG"
fi

shasum -a 256 "$OUT_DMG" > "${OUT_DMG}.sha256"
md5 -r "$OUT_DMG" > "${OUT_DMG}.md5"

echo "==> DMG ready: $OUT_DMG"
cat "${OUT_DMG}.sha256"
