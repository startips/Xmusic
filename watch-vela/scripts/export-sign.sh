#!/usr/bin/env bash
set -euo pipefail

# Export Xmusic Android keystore (release or debug) into Xiaomi Vela PEM files:
#   watch-vela/sign/<mode>/certificate.pem
#   watch-vela/sign/<mode>/private.pem
#
# Xiaomi interconnect requires the watch .rpk and Android APK to share the exact
# same package name (com.startips.xmusic) AND signing certificate.

MODE="${1:-release}"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WATCH_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
REPO_ROOT="$(cd "${WATCH_DIR}/.." && pwd)"

if [[ "${MODE}" != "release" && "${MODE}" != "debug" ]]; then
  echo "Usage: $0 [release|debug]" >&2
  exit 1
fi

if [[ "${MODE}" == "release" ]]; then
  PROPS_FILE="${REPO_ROOT}/keystore.properties"
  if [[ ! -f "${PROPS_FILE}" ]]; then
    echo "ERROR: ${PROPS_FILE} not found. Use '$0 debug' to sign with app/debug.keystore instead." >&2
    exit 1
  fi
  get_prop() {
    grep -E "^${1}=" "${PROPS_FILE}" | head -n 1 | cut -d'=' -f2- | tr -d '\r' | sed 's/^[[:space:]]*//;s/[[:space:]]*$//'
  }
  RAW_STORE_FILE="$(get_prop storeFile)"
  STORE_PASS="$(get_prop storePassword)"
  KEY_ALIAS="$(get_prop keyAlias)"
  KEY_PASS="$(get_prop keyPassword)"
  if [[ "${RAW_STORE_FILE}" = /* ]]; then
    KEYSTORE_PATH="${RAW_STORE_FILE}"
  elif [[ -f "${REPO_ROOT}/app/${RAW_STORE_FILE}" ]]; then
    KEYSTORE_PATH="${REPO_ROOT}/app/${RAW_STORE_FILE}"
  else
    KEYSTORE_PATH="${REPO_ROOT}/${RAW_STORE_FILE}"
  fi
else
  KEYSTORE_PATH="${REPO_ROOT}/app/debug.keystore"
  STORE_PASS="android"
  KEY_ALIAS="androiddebugkey"
  KEY_PASS="android"
fi

if [[ ! -f "${KEYSTORE_PATH}" ]]; then
  echo "ERROR: Keystore not found at ${KEYSTORE_PATH}" >&2
  exit 1
fi

OUT_DIR="${WATCH_DIR}/sign/${MODE}"
mkdir -p "${OUT_DIR}"
TMP_DIR="$(mktemp -d /tmp/xmusic-vela-XXXXXX)"
TMP_P12="${TMP_DIR}/keystore.p12"
trap 'rm -rf "${TMP_DIR}"' EXIT

# Convert JKS/PKCS12 keystore entry into a fresh temporary PKCS12 archive
keytool -importkeystore \
  -srckeystore "${KEYSTORE_PATH}" \
  -srcstorepass "${STORE_PASS}" \
  -srcalias "${KEY_ALIAS}" \
  -srckeypass "${KEY_PASS}" \
  -destkeystore "${TMP_P12}" \
  -deststoretype PKCS12 \
  -deststorepass "${STORE_PASS}" \
  -destkeypass "${STORE_PASS}" \
  -noprompt >/dev/null

# Extract certificate and unencrypted private key (handle OpenSSL 3 legacy fallback)
if ! openssl pkcs12 -in "${TMP_P12}" -passin "pass:${STORE_PASS}" -clcerts -nokeys -out "${OUT_DIR}/certificate.pem" 2>/dev/null; then
  openssl pkcs12 -legacy -in "${TMP_P12}" -passin "pass:${STORE_PASS}" -clcerts -nokeys -out "${OUT_DIR}/certificate.pem"
fi

if ! openssl pkcs12 -in "${TMP_P12}" -passin "pass:${STORE_PASS}" -nocerts -nodes -out "${OUT_DIR}/private.pem" 2>/dev/null; then
  openssl pkcs12 -legacy -in "${TMP_P12}" -passin "pass:${STORE_PASS}" -nocerts -nodes -out "${OUT_DIR}/private.pem"
fi

chmod 600 "${OUT_DIR}/private.pem"

# aiot release always reads watch-vela/sign/release/, so mirror debug certs there when requested
if [[ "${MODE}" == "debug" ]]; then
  mkdir -p "${WATCH_DIR}/sign/release"
  cp "${OUT_DIR}/certificate.pem" "${WATCH_DIR}/sign/release/certificate.pem"
  cp "${OUT_DIR}/private.pem" "${WATCH_DIR}/sign/release/private.pem"
  chmod 600 "${WATCH_DIR}/sign/release/private.pem"
fi

SHA256="$(openssl x509 -in "${OUT_DIR}/certificate.pem" -noout -fingerprint -sha256 | cut -d'=' -f2)"
echo "[export-sign] Exported ${MODE} certificate & private key to ${OUT_DIR}"
echo "[export-sign] Cert SHA-256: ${SHA256}"
