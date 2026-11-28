#!/bin/sh
# Installs the Android SDK packages that toolchain.env pins into $ANDROID_HOME:
# the command-line tools from their archive, checked against the SHA-1 the SDK
# repository lists, then the platform and the NDK through sdkmanager, which
# checks each download itself. `make toolchain-install` passes toolchain.env in
# the environment; CI runs it on an empty $ANDROID_HOME.
set -eu

sdk=${ANDROID_HOME:?ANDROID_HOME is not set}
repo=https://dl.google.com/android/repository
tools="$sdk/cmdline-tools/latest"

installed=$(sed -n 's/^Pkg\.Revision=//p' "$tools/source.properties" 2>/dev/null || true)
if [ "$installed" != "$ANDROID_CMDLINE_TOOLS" ]; then
	tmp=$(mktemp -d)
	trap 'rm -rf "$tmp"' EXIT
	curl -fsSL -o "$tmp/tools.zip" "$repo/$ANDROID_CMDLINE_TOOLS_LINUX_ZIP"
	echo "$ANDROID_CMDLINE_TOOLS_LINUX_SHA1  $tmp/tools.zip" | sha1sum -c -
	unzip -q "$tmp/tools.zip" -d "$tmp"
	rm -rf "$tools"
	mkdir -p "$sdk/cmdline-tools"
	mv "$tmp/cmdline-tools" "$tools"
fi

sdkmanager="$tools/bin/sdkmanager --sdk_root=$sdk"
yes | $sdkmanager --licenses >/dev/null || true
$sdkmanager --install "platforms;$ANDROID_PLATFORM" "ndk;$ANDROID_NDK"
