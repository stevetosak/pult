#!/bin/sh
# Prints the app's version for a release tag: PULT_VERSION_NAME and
# PULT_VERSION_CODE as KEY=value lines. A tag is v<major>.<minor>.<patch> with
# minor and patch below 100; the code is major*10000 + minor*100 + patch, so
# every higher tag has a higher code and installs over the one before.
# Usage: version.sh <tag>
set -eu

tag=${1:?usage: version.sh <tag>}
case $tag in
v*.*.*) ;;
*) echo "not a release tag: $tag (want v<major>.<minor>.<patch>)" >&2; exit 1 ;;
esac
version=${tag#v}
if ! printf '%s\n' "$version" | grep -Eq '^(0|[1-9][0-9]*)\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)$'; then
	echo "not a release tag: $tag (want v<major>.<minor>.<patch>, minor and patch below 100)" >&2
	exit 1
fi
IFS=. read -r major minor patch <<END
$version
END
echo "PULT_VERSION_NAME=$version"
echo "PULT_VERSION_CODE=$((major * 10000 + minor * 100 + patch))"
