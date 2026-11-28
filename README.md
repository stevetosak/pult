# Pult

Pult is an Android app for remote access to your own machines. Each machine
describes the actions it offers (unlock a password vault, keep the machine
awake, start a session) in a small action file; the app lists them and runs
any of them with one tap, over SSH. An action that asks for input, such as a
password prompt, runs in a real terminal on the phone.

The name is the Macedonian *пулт*: a control desk.

## Status

The first version is released: the `pult` command for each machine (`check`,
`list`, `run`, `host-key`) and the Android app with one-tap Actions, a Shell
and terminal Runs. The signed APK of each version is on the
[Releases](https://github.com/stevetosak/pult/releases) page.

- [The first version](docs/plans/first-version-actions-and-a-terminal-from-the-phone.md): the Plan, done.
- [UI and UX polish](docs/plans/ui-and-ux-polish-of-the-app.md): the next Plan, proposed.
- [A Go core behind Kotlin and Compose screens](docs/adr/0001-a-go-core-behind-kotlin-and-compose-screens.md): the stack.
- [Actions live on each machine and are read over SSH](docs/adr/0002-actions-live-on-each-machine-and-are-read-over-ssh.md): the machine side.
- [The Action file is strict YAML, and a pin covers the whole Action](docs/adr/0003-the-action-file-is-strict-yaml-and-a-pin-covers-the-whole-action.md): the Action file format v1.
- [pult refuses before a Run starts, and then replaces itself with sh](docs/adr/0004-pult-refuses-before-a-run-starts-and-then-replaces-itself-with-sh.md): the `pult` command.
- [The Bridge returns handles for network calls, and errors with a code](docs/adr/0005-the-bridge-returns-handles-for-network-calls-and-errors-with-a-code.md): the Bridge.
- [The app is a host of Panels, wired by its own code, in the tosak theme](docs/adr/0006-the-app-is-a-host-of-panels-with-own-code-wiring-and-the-tosak-theme.md): the app's structure.
- [The Machines Panel runs on one tap and asks only where it must](docs/adr/0007-the-machines-panel-runs-on-one-tap-and-asks-only-where-it-must.md): the screens.
- [CONTEXT.md](CONTEXT.md): the words this project uses.

## The pult command on a machine

`make install` builds `pult` from the checkout into `~/.local/bin` (`PREFIX`
changes the place). There are no release binaries yet.

The app runs `pult` over SSH as a command. The SSH server starts it with the
user's shell as `$SHELL -c`, which is not a login shell and reads neither
`~/.profile` nor `~/.zprofile`; Tailscale SSH also gives that shell a fixed
default `PATH`. `pult`, and each tool an action calls, must therefore be found
on the `PATH` of a non-login `$SHELL -c`. For zsh, every shell reads
`~/.zshenv`:

```sh
typeset -U path; path=("$HOME/.local/bin" $path)
```

Another shell needs the same line in the file that its non-login `-c` form
reads, or `pult` in a directory of the default `PATH`, such as
`/usr/local/bin`.

The action file is `~/.config/pult/actions.yaml`, with mode 0600 in a
directory with mode 0700; `pult` refuses a file that others can change.
[examples/actions.yaml](examples/actions.yaml) is a template with the first
actions: unlock, check and lock an rbw vault, keep the machine awake and allow
sleep again, lock the screen, and start a Claude Code session with Remote
Control in a herdr tab. `pult check` names each fault with its line, and
`pult list` shows what the app will list.

At the first connection the app shows the machine's host key fingerprint
before it trusts it. `pult host-key` prints the fingerprints to compare with:
those of OpenSSH from `/etc/ssh`, and those of Tailscale SSH from
`/var/lib/tailscale/ssh`, which only root reads and which `ssh-keygen` 8.9
cannot parse (PKCS#8). When a directory needs root, it prints the `sudo`
command with its own full path, since `sudo` does not search `~/.local/bin`.

## Building the Core for Android

`make bind` builds the Go Core into an Android library, `build/core.aar`, for
the phone (arm64) and the emulator (amd64). It needs the Android SDK in
`$ANDROID_HOME` (default `~/Android/Sdk`) and a JDK with `javac`. The SDK
packages are pinned in [toolchain.env](toolchain.env), and gomobile and gobind
in `go.mod`.

`make toolchain-install` installs the pinned packages: the command-line tools
from the Linux archive that
[Google's SDK repository](https://dl.google.com/android/repository/repository2-3.xml)
lists for the pinned version, checked against its SHA-1, then the platform and
the NDK through `sdkmanager`, which checks each download. `make
toolchain-check` compares what is installed with the pins and prints the
install command for each difference. CI runs both on an empty SDK, then
`make test` and `make app`
([.github/workflows/ci.yml](.github/workflows/ci.yml)).

## The release key

A release APK is signed with the Operator's release key: an RSA 4096 key with
the alias `pult` in a PKCS12 keystore, valid until 2054. Android installs an
update only when it is signed with the same key, so the key lives as long as
the app. The Operator keeps it in the password manager, the keystore and its
password in two items; CI gets them from the repository secrets
`PULT_SIGNING_KEYSTORE_B64` (the keystore as base64) and
`PULT_SIGNING_PASSWORD`.

`make release` builds the signed APK when `PULT_SIGNING_KEYSTORE` names the
keystore file and `PULT_SIGNING_PASSWORD` holds its password; without them the
release build is unsigned. It runs Gradle without the configuration cache, so
the password is never written into it, and then
[scripts/apk-verify.sh](scripts/apk-verify.sh) checks that the APK's only
signer is the certificate in [release-cert.sha256](release-cert.sha256). That
digest is public: `apksigner verify --print-certs` shows it for any APK, so a
downloaded APK can be checked against it the same way. On master, CI runs
`make release` and keeps the APK as an artifact.

## Releases

A tag `v<major>.<minor>.<patch>` on a master commit makes a GitHub Release
([.github/workflows/release.yml](.github/workflows/release.yml)): the Go tests
run, `make release` builds the APK signed with the release key and checks its
signer, and the release gets `pult-<version>.apk` with its SHA-256. The version
comes from the tag ([scripts/version.sh](scripts/version.sh)): the version
code is major×10000 + minor×100 + patch, so a higher tag always has a higher
code and installs over the release before it.

The debug build is a separate app, `net.tosak.pult.debug` ("Pult debug"), so
it installs beside a release without touching the release's Machines and
pins.
