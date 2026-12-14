#!/usr/bin/env bash
set -euo pipefail
umask 077
repository=yasintake23-tech/Erneys-code
backup=${1:?Pass an absolute directory outside the repository on durable private storage}
case "$backup" in /*) ;; *) echo 'Use an absolute backup directory.' >&2; exit 2;; esac
resolved=$(realpath -m "$backup")
root=$(git rev-parse --show-toplevel)
case "$resolved/" in "$root/"*) echo 'Keep signing credentials outside the repository.' >&2; exit 2;; esac
gh api "repos/$repository/actions/secrets/public-key" --silent
# Refuse to replace an already initialized signing identity implicitly.
if gh secret list -R "$repository" --json name --jq '.[].name' | grep -Fxq ERNEYS_SIGNING_CERT_SHA256; then
    echo 'A signing identity is already configured. Restore and verify its original backup.' >&2
    exit 2
fi
mkdir -p "$resolved"
chmod 700 "$resolved"
store="$resolved/erneys-release.p12"
password_file="$resolved/keystore-password"
if [[ ! -e "$store" && ! -e "$password_file" ]]; then
    (set -o noclobber; openssl rand -hex 32 > "$password_file")
    export ERNEYS_KEY_PASSWORD="$(cat "$password_file")"
    keytool -genkeypair -alias erneys-release -keyalg RSA -keysize 3072 -validity 12000 \
        -dname 'CN=ERNEYS CODE, O=ERNEYS STUDIO' -storetype PKCS12 -keystore "$store" \
        -storepass:env ERNEYS_KEY_PASSWORD -keypass:env ERNEYS_KEY_PASSWORD -noprompt
fi
test -s "$store" && test -s "$password_file"
export ERNEYS_KEY_PASSWORD="$(cat "$password_file")"
fingerprint=$(keytool -exportcert -alias erneys-release -keystore "$store" -storepass:env ERNEYS_KEY_PASSWORD |
    sha256sum | cut -d ' ' -f1)
base64 -w0 "$store" | gh secret set ERNEYS_SIGNING_STORE_BASE64 -R "$repository"
printf '%s' "$ERNEYS_KEY_PASSWORD" | gh secret set ERNEYS_SIGNING_STORE_PASSWORD -R "$repository"
printf '%s' "$ERNEYS_KEY_PASSWORD" | gh secret set ERNEYS_SIGNING_KEY_PASSWORD -R "$repository"
printf '%s' erneys-release | gh secret set ERNEYS_SIGNING_KEY_ALIAS -R "$repository"
printf '%s' "$fingerprint" | gh secret set ERNEYS_SIGNING_CERT_SHA256 -R "$repository"
printf 'Permanent signing certificate SHA-256: %s\n' "$fingerprint"
