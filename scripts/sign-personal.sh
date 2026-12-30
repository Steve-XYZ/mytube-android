#!/usr/bin/env bash
# Owner-only, offline signing. No key generation, secret export or publication.
set -euo pipefail
set +x
umask 077
die() { printf '%s\n' "$1" >&2; exit 1; }
[[ $# == 3 ]] || die "Usage: sign-personal.sh UNSIGNED_ARM64.apk OUTPUT.apk FIRST-INSTALL|PREVIOUS_SIGNED.apk"
input=$1
dest=$2
previous=$3
vault=${MYTUBE_PERSONAL_VAULT:?Set MYTUBE_PERSONAL_VAULT to the private signing directory outside the checkout}
vault=$(cd "$vault" && pwd -P)
root=$(cd "$(dirname "$0")/.." && pwd -P)
[[ "$vault/" != "$root/"* ]] || die "Keep the signing directory outside the checkout."
for name in personal.p12 password.txt certificate.sha256; do
  [[ -f "$vault/$name" && ! -L "$vault/$name" && -s "$vault/$name" ]] || die "Missing owner signing configuration."
done
pin=$(tr -d '[:space:]:' < "$vault/certificate.sha256" | tr A-F a-f)
[[ "$pin" =~ ^[0-9a-f]{64}$ ]] || die "Invalid certificate pin."
case "$pin" in
  ac2065b0a759b7a927166712d116d123f7cb50fb37a27b1e8c39f6b4dcac5a48|d1898fae78d6daec3bc9db13b88a1f00a81a1a4c83b2bc5420b500f796615629)
    die "Use a dedicated Personal signer." ;;
esac
[[ ! -e "$dest" && ! -L "$dest" ]] || die "Output already exists."
check_identity() {
  local info code
  info=$(aapt dump badging "$1")
  grep -q "^package: name='com\.mytube\.android\.personal' " <<< "$info" || die "Unexpected package."
  grep -Fxq "native-code: 'arm64-v8a'" <<< "$info" || die "ARM64 only."
  grep -Fxq "application-label:'MyTube Personal'" <<< "$info" || die "Unexpected label."
  if grep -q '^application-debuggable' <<< "$info"; then die "Debug builds are not eligible."; fi
  code=$(sed -n "s/^package: .*versionCode='\([0-9]*\)'.*/\1/p" <<< "$info")
  [[ "$code" =~ ^[1-9][0-9]*$ ]] || die "Invalid version."
  echo "$code"
}
check_signed() {
  local cert
  cert=$(apksigner verify --print-certs "$1" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
  [[ "$cert" == "$pin" ]] || die "Signer mismatch."
}
code=$(check_identity "$input")
if apksigner verify "$input" >/dev/null 2>&1; then die "Refusing to re-sign an APK."; fi
if [[ "$previous" == FIRST-INSTALL ]]; then
  ((code == 1)) || die "First install must use Personal version code 1."
else
  check_signed "$previous"
  old=$(check_identity "$previous")
  ((code > old)) || die "Increase releaseNumber above the previous version."
fi
# Verify the alias before using it, then verify the APK independently.
key=$(keytool -exportcert -keystore "$vault/personal.p12" -storetype PKCS12 \
  -storepass:file "$vault/password.txt" -alias mytube-personal | shasum -a 256 | cut -d' ' -f1)
[[ "$key" == "$pin" ]] || die "Keystore does not match the pinned owner certificate."
tmp=$(mktemp -d "$(dirname "$dest")/.personal-XXXXXXXX")
trap 'rm -f "$tmp/app.apk" "$tmp/app.apk.idsig"; rmdir "$tmp"' EXIT
apksigner sign --ks "$vault/personal.p12" --ks-key-alias mytube-personal \
  --ks-pass "file:$vault/password.txt" \
  --out "$tmp/app.apk" "$input"
check_signed "$tmp/app.apk"
[[ "$(check_identity "$tmp/app.apk")" == "$code" ]] || die "Package changed."
zipalign -c 4 "$tmp/app.apk"
ln "$tmp/app.apk" "$dest"
shasum -a 256 "$dest"
