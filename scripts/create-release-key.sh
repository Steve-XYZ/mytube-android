#!/usr/bin/env bash
# Creates the one key that signs every published installer and stores it in the
# repository secrets. Run it once. It never replaces a key that already exists,
# because a new key would force everyone to uninstall the app.
set -euo pipefail
cd "$(dirname "$0")/.."

folder="$HOME/.mytube-release"
keystore="$folder/release.p12"
password="$folder/password.txt"

command -v gh > /dev/null || { echo "Install the GitHub CLI first: brew install gh && gh auth login"; exit 1; }
gh auth status > /dev/null || { echo "Sign in first: gh auth login"; exit 1; }
secrets="$(gh secret list)"
if grep -q '^RELEASE_KEYSTORE\b' <<< "$secrets"; then
  echo "This repository already has a signing key. Nothing changed."
  exit 0
fi

studio="/Applications/Android Studio.app/Contents/jbr/Contents/Home/bin/keytool"
keytool="keytool"
if [[ -x "$studio" ]]; then keytool="$studio"; fi

umask 077
mkdir -p "$folder"
if [[ ! -f "$keystore" ]]; then
  openssl rand -hex 24 > "$password"
  "$keytool" -genkeypair -keystore "$keystore" -storetype PKCS12 -alias mytube \
    -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=MyTube" -storepass:file "$password"
fi

tr -d '\n' < "$password" | gh secret set RELEASE_KEYSTORE_PASSWORD
base64 < "$keystore" | tr -d '\n' | gh secret set RELEASE_KEYSTORE
gh workflow run release.yml --ref main

echo
echo "Done. Back up $folder somewhere safe. GitHub cannot give the key back."
echo "The installer will be ready in about 15 minutes:"
echo "https://github.com/Steve-XYZ/mytube-android/releases/latest/download/MyTube.apk"
