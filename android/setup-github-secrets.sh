#!/usr/bin/env bash
set -Eeuo pipefail

fail() {
  echo "Error: $*" >&2
  exit 1
}

for command in gh keytool jarsigner jar base64 tr wc mktemp; do
  command -v "$command" >/dev/null 2>&1 || fail "'$command' is required. Run inside nix-shell android/shell.nix."
done

gh auth status >/dev/null 2>&1 || fail "Authenticate first with 'gh auth login'."

repo_default="$(gh repo view --json nameWithOwner --jq .nameWithOwner 2>/dev/null || true)"
read -r -p "GitHub repository [${repo_default:-owner/repo}]: " repo
repo="${repo:-$repo_default}"
[[ -n "$repo" ]] || fail "A GitHub repository is required."

keystore_default="${ANDROID_KEYSTORE_FILE:-}"
read -r -e -p "Path to the existing release keystore [${keystore_default:-}]: " keystore
keystore="${keystore:-$keystore_default}"
[[ -n "$keystore" ]] || fail "A keystore path is required. This script does not create a keystore."
keystore="${keystore/#\~/$HOME}"
[[ -f "$keystore" && -r "$keystore" ]] || fail "Keystore is not a readable file: $keystore"
keystore="$(cd "$(dirname "$keystore")" && pwd)/$(basename "$keystore")"

alias_default="${ANDROID_KEY_ALIAS:-barcode-keyboard}"
read -r -p "Keystore key alias [$alias_default]: " key_alias
key_alias="${key_alias:-$alias_default}"

read -r -s -p "Local keystore password: " store_password
printf '\n'
[[ -n "$store_password" ]] || fail "The keystore password cannot be empty."
read -r -s -p "Private-key password [Enter uses keystore password]: " key_password
printf '\n'
key_password="${key_password:-$store_password}"

# Validate the keystore, alias, and both passwords locally before uploading any secrets.
probe_dir="$(mktemp -d)"
trap 'rm -rf "$probe_dir"; unset store_password key_password' EXIT
printf 'signing validation\n' > "$probe_dir/probe.txt"
jar --create --file "$probe_dir/probe.jar" -C "$probe_dir" probe.txt
if ! ANDROID_STORE_PASSWORD="$store_password" keytool -list \
    -keystore "$keystore" -storepass:env ANDROID_STORE_PASSWORD -alias "$key_alias" \
    >/dev/null 2>&1; then
  fail "Could not open the keystore or find alias '$key_alias'; check the local password and alias."
fi
if ! ANDROID_STORE_PASSWORD="$store_password" ANDROID_KEY_PASSWORD="$key_password" \
    jarsigner -keystore "$keystore" -storepass:env ANDROID_STORE_PASSWORD \
    -keypass:env ANDROID_KEY_PASSWORD "$probe_dir/probe.jar" "$key_alias" \
    >/dev/null 2>&1; then
  fail "Could not unlock the private key for alias '$key_alias'; check its password."
fi

keystore_bytes="$(wc -c < "$keystore")"
encoded_bytes=$(( ((keystore_bytes + 2) / 3) * 4 ))
(( encoded_bytes <= 49152 )) || fail "Base64 keystore would exceed GitHub's 48 KiB secret limit."

cat <<EOF

This will replace these GitHub Actions repository secrets in: $repo
  ANDROID_KEYSTORE_BASE64
  ANDROID_KEYSTORE_PASSWORD
  ANDROID_KEY_ALIAS
  ANDROID_KEY_PASSWORD

The keystore and passwords are not written to this repository.
EOF
read -r -p "Continue? [y/N] " confirmation
[[ "$confirmation" == [yY] || "$confirmation" == [yY][eE][sS] ]] || {
  echo "Cancelled; no GitHub secrets were changed."
  exit 0
}

set_secret() {
  local name="$1"
  local value="$2"
  printf '%s' "$value" | gh secret set "$name" --repo "$repo" >/dev/null
  printf 'Set %s\n' "$name"
}

base64 < "$keystore" | tr -d '\r\n' | gh secret set ANDROID_KEYSTORE_BASE64 --repo "$repo" >/dev/null
printf 'Set ANDROID_KEYSTORE_BASE64\n'
set_secret ANDROID_KEYSTORE_PASSWORD "$store_password"
set_secret ANDROID_KEY_ALIAS "$key_alias"
set_secret ANDROID_KEY_PASSWORD "$key_password"

echo "GitHub signing secrets configured."
