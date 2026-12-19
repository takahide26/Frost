#!/usr/bin/env bash
set -euo pipefail
umask 077
repo="$(gh repo view --json nameWithOwner --jq .nameWithOwner)"
[[ "$repo" == */Frost ]] || { echo "Not a Frost repository: $repo"; exit 1; }
dir="$HOME/.frost-signing"
key="$dir/frost.jks"
pass="$dir/password"
mkdir -p "$dir"
if [[ ! -e "$key" && ! -e "$pass" ]]; then
  # Never silently make a replacement key for a repository that already has signing secrets.
  existing="$(gh secret list --repo "$repo")"
  if grep -q 'FROST_KEY' <<<"$existing"; then echo "Existing signing secrets detected. Restore your original key and password first."; exit 1; fi
  openssl rand -hex 24 > "$pass"
  keytool -genkeypair -storetype PKCS12 -keystore "$key" -alias frost -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Frost' -storepass:file "$pass" -keypass:file "$pass"
fi
[[ -s "$key" && -s "$pass" ]] || { echo "Signing files incomplete. Restore the original key/password."; exit 1; }
keytool -list -keystore "$key" -storepass:file "$pass" -alias frost >/dev/null
base64 -w0 "$key" | gh secret set FROST_KEYSTORE_BASE64 --repo "$repo"
tr -d '\r\n' < "$pass" | gh secret set FROST_KEY_PASSWORD --repo "$repo"
echo "Persistent signing key saved in $dir (back it up privately)."
gh workflow run release.yml --repo "$repo" --ref main
echo "Build: https://github.com/$repo/actions"
echo "APK:   https://github.com/$repo/releases"
