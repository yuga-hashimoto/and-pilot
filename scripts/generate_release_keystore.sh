#!/usr/bin/env bash
set -euo pipefail

KEYSTORE_PATH="${1:-$HOME/.android/andpilot-upload.jks}"
KEY_ALIAS="${2:-andpilot-upload}"

if [[ -f "$KEYSTORE_PATH" ]]; then
  echo "Keystore already exists at: $KEYSTORE_PATH"
  exit 1
fi

mkdir -p "$(dirname "$KEYSTORE_PATH")"
keytool -genkeypair \
  -v \
  -keystore "$KEYSTORE_PATH" \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000 \
  -alias "$KEY_ALIAS"

cat <<EOF

Keystore generated at: $KEYSTORE_PATH

To build a signed Play Store AAB locally:
  export AND_PILOT_STORE_FILE="$KEYSTORE_PATH"
  export AND_PILOT_KEY_ALIAS="$KEY_ALIAS"
  export AND_PILOT_STORE_PASSWORD="<your-store-password>"
  export AND_PILOT_KEY_PASSWORD="<your-key-password>"
  ./gradlew bundlePlayRelease assembleDirectRelease

For GitHub Actions release.yml, set repository secrets:
  - AND_PILOT_KEYSTORE_BASE64 (base64 -i "$KEYSTORE_PATH" | tr -d '\n')
  - AND_PILOT_STORE_PASSWORD
  - AND_PILOT_KEY_ALIAS
  - AND_PILOT_KEY_PASSWORD
EOF
