# The pult command for this Machine. `make install` puts it in ~/.local/bin,
# which must be on the PATH of a non-login `$SHELL -c`: the app runs pult
# over SSH in such a shell (README.md).
PREFIX ?= $(HOME)/.local
BINDIR ?= $(PREFIX)/bin

# The Android toolchain pins, and the Core's Android library for the phone
# (arm64) and the emulator (amd64), bound through the Bridge (mobile/).
include toolchain.env
ANDROID_HOME ?= $(HOME)/Android/Sdk
export ANDROID_HOME ANDROID_CMDLINE_TOOLS ANDROID_CMDLINE_TOOLS_LINUX_ZIP ANDROID_CMDLINE_TOOLS_LINUX_SHA1 ANDROID_PLATFORM ANDROID_NDK ANDROID_MIN_API
CORE_AAR := build/core.aar
# The app's Gradle build reads the Core from this local Maven folder.
CORE_M2_AAR := build/m2/pult/core/dev/core-dev.aar
CORE_TARGETS := android/arm64,android/amd64
CORE_VERSION ?= $(shell git describe --always --dirty 2>/dev/null || echo dev)

.PHONY: build install test toolchain-check toolchain-install bind corecli-android app release

build:
	go build -trimpath -o bin/pult ./cmd/pult

# install replaces the file instead of writing into it, so a running pult
# never sees a half-written binary.
install: build
	install -d $(DESTDIR)$(BINDIR)
	install -m 0755 bin/pult $(DESTDIR)$(BINDIR)/pult

test:
	go vet ./...
	go test ./...

# corecli, the Core's test client, for the phone (arm64); it runs through
# adb and is never installed on a Machine.
corecli-android:
	CGO_ENABLED=0 GOOS=linux GOARCH=arm64 go build -trimpath -o bin/corecli-arm64 ./cmd/corecli

toolchain-check:
	sh scripts/toolchain-check.sh

toolchain-install:
	sh scripts/toolchain-install.sh

# gomobile takes the newest NDK under $ANDROID_HOME/ndk and the first gobind
# on the PATH, so bind names the pinned NDK and puts a gobind built from
# go.mod first.
bind: toolchain-check
	go build -o bin/gobind golang.org/x/mobile/cmd/gobind
	install -d $(dir $(CORE_AAR))
	PATH="$(CURDIR)/bin:$$PATH" ANDROID_NDK_HOME="$(ANDROID_HOME)/ndk/$(ANDROID_NDK)" \
		go tool gomobile bind -target=$(CORE_TARGETS) -androidapi $(ANDROID_MIN_API) -trimpath \
		-ldflags "-X github.com/stevetosak/pult/core.version=$(CORE_VERSION)" \
		-o $(CORE_AAR) ./mobile
	install -D -m 0644 $(CORE_AAR) $(CORE_M2_AAR)

# app binds the Core, then builds the debug app and runs its unit tests.
app: bind
	cd android && ./gradlew assembleDebug testDebugUnitTest

# release builds the app signed with the release key, which the environment
# names (PULT_SIGNING_KEYSTORE, PULT_SIGNING_PASSWORD), and checks its signer
# against release-cert.sha256. Without the configuration cache, the password
# is never written into it.
RELEASE_APK := android/app/build/outputs/apk/release/app-release.apk

release: bind
	cd android && ./gradlew --no-configuration-cache assembleRelease
	sh scripts/apk-verify.sh $(RELEASE_APK)
