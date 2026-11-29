# pult — agent guide

## Repo purpose

Pult is the Operator's control center on the phone. Its first part is remote
access to the Operator's machines: one-tap Actions read from each Machine's
Action file, and a terminal, over SSH. More parts follow (next: the management
of notifications), so the app's root and its modules are built to take new
parts without changes to the others. The words are defined in
[CONTEXT.md](CONTEXT.md); use them.

## Layout (planned)

```
go.mod                  module github.com/stevetosak/pult; gomobile and gobind pinned as tools
toolchain.env           the Android SDK packages pinned (KEY=value); make toolchain-check, make bind
scripts/                build helpers the Makefile runs
action/                 the Action file format: parse, validate, canonical hash, Parameters to environment
fingerprint/            the grouped form of a host key fingerprint, shared by pult host-key and the Core
cmd/pult/               the machine command: check, list, run
core/                   the app's Go logic: Machines, SSH sessions, Runs, history, pins
mobile/                 the Bridge that gomobile binds; thin, JSON in and out, callback interfaces
internal/               test helpers of the Core and the Bridge: an SSH server, a fake pult
android/                the Gradle project: Kotlin, Jetpack Compose, Material 3; modules :app, :base,
                        :bridge, :machines (ADR 0006)
docs/adr/               decisions
docs/plans/             Plans (kalfa reads docs/plans/*.md)
```

## Rules

- The `action` package is the only definition of the Action file format. The
  machine command and the Core both import it; Kotlin never parses an Action
  file or computes a pin.
- The Bridge holds no logic that a Go test cannot reach. Structured values cross
  it as JSON; streams come back through interfaces that Kotlin implements. The
  Bridge recovers a panic and returns it as an error. Network calls return a
  handle, errors are JSON with a code, and every Kotlin callback returns an
  error (ADR 0005).
- A Panel is a Gradle module that depends on `:base` (and `:bridge` when it
  uses the Core), never on another Panel. A new Panel is one Gradle module, a
  new Feature one package in its Panel's module, and each is one line in its
  explicit list; neither changes another (ADR 0006).
- A Parameter reaches a command only as an environment variable. Never build
  command text from a value: the Core sends values to `pult run` only as
  `--params <base64url>` (ADR 0002, amendment).
- The canonical form of an Action is held by golden tests. A change that alters
  a golden hash is a breaking change: it needs a new canonical form beside
  `v1`, never an edit of `v1` (ADR 0003).
- `pult run` replaces itself with the command (exec). No Pult code reads or
  copies what is typed into a terminal Run, and nothing stores the Secret
  field's text or terminal input.
- Pin every toolchain and dependency version (Go, gomobile, Android SDK, NDK,
  Gradle, the Android Gradle Plugin, connectbot/termlib).
- The repository is public: no machine names, addresses, tailnet names,
  account names or working notes in commits, docs or tests. Tests use example
  values.
- The Operator creates every secret value (the release signing key included).
  An agent never reads, generates or prints one.

## Docs

Decisions go in `docs/adr/NNNN-<title>.md` (front matter `status`, `date`; the
title is the decision). Plans go in `docs/plans/` with a `**Done when:**` line
for each part; `kalfa plan check` must pass. Docs are impersonal narrative
prose.
