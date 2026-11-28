#!/bin/sh
# Verifies an APK's signature with apksigner and checks that its signer is the
# release key: the SHA-256 digest of the signer's certificate must equal the
# one in release-cert.sha256. The digest is public; anyone can read it from
# the APK. Usage: apk-verify.sh <apk>
set -eu

apk=${1:?usage: apk-verify.sh <apk>}
sdk=${ANDROID_HOME:?ANDROID_HOME is not set}
want=$(grep -v '^#' "$(dirname "$0")/../release-cert.sha256" | tr -d ' \n' | tr 'A-F' 'a-f')
[ -n "$want" ] || { echo "release-cert.sha256 holds no digest" >&2; exit 1; }

# The build-tools that the Android Gradle Plugin installed for the build.
apksigner=$(ls -d "$sdk"/build-tools/*/apksigner | sort -V | tail -n 1)
out=$("$apksigner" verify --print-certs "$apk")
signers=$(printf '%s\n' "$out" | grep -c 'certificate SHA-256 digest' || true)
have=$(printf '%s\n' "$out" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')

if [ "$signers" -ne 1 ] || [ "$have" != "$want" ]; then
	echo "FAIL $apk: signer $have ($signers signer(s)), want $want" >&2
	exit 1
fi
echo "ok   $apk: signed by the release key $have"
