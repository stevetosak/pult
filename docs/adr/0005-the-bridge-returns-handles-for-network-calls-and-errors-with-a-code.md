---
status: accepted
date: 2026-11-28
---

# The Bridge returns handles for network calls, and errors with a code

[ADR 0001](0001-a-go-core-behind-kotlin-and-compose-screens.md) fixed the frame
of the Bridge: simple types, JSON for structured values, interfaces that Kotlin
implements for streams, no logic out of reach of a Go test, and a panic turned
into an error. gobind carries numbers, strings, byte slices, errors,
interfaces, and structs of those; it does not carry a `context.Context`, a map,
a slice of structs or a typed error. Three questions were left, and the
Operator chose an answer to each.

**A call that goes over the network returns a handle at once.** A login can
wait without a time limit for a Tailscale SSH check, so every network call must
be stoppable. Connect, Actions and an output Run return a `Call`, with `Cancel`
and `WaitResult`, which returns the result as JSON. A terminal Run and the
Shell return a `Terminal`: its `WaitResult` covers the login as well as the
process, `TerminalOutput.Opened` says when keys can be sent, `Write` before
that is an error, and `Resize` before that sets the size the terminal opens
with. Kotlin calls `WaitResult` on a background thread and `Cancel` or `Close`
when its coroutine is cancelled. The calls that only read or write the app's
files (Machines, AddMachine, RemoveMachine, History, ConfirmAction,
PinHostKey) stay plain calls. The method is not named `Wait`, because gobind
would make it Java's `wait()`, which `Object` declares final.

**Every error is JSON with a code.** The text of each error is an object with
`code` and `message`, so Kotlin decodes one sealed class instead of matching
words that can change. The codes are `unpinned` (with the `key` the Machine
showed), `hostKeyChanged` (with `key` and `pinned`), `notConfirmed`,
`wrongKind`, `connectionLost`, `stopped` (with `exitCode` when the command
ended on the signal), `notFound`, `invalid` (with `faults`, each with the
`field` it names, for the values of a Run the Parameter, so the form shows a
refusal at its field and Kotlin checks no value itself), `panic` (with the Go stack in
`detail`) and `internal`. The Core marks an input it refuses with
`core.ErrInvalid` without changing the error's text, so `invalid` covers its
own checks and the Bridge's decoding alike.

**Kotlin passes back the JSON it got, unchanged.** Confirm and Run take the
`action` object of an Actions result, and PinHostKey takes the `key` of an
`unpinned` error. Go decodes them strictly (an unknown field is refused) and
checks them again: the Core compares the pin, and the key's fingerprint must
be its own. Confirm therefore stores what the Operator saw, and an Action
whose file changed after the list was read is refused as not confirmed. Ids
with a listing kept in the Bridge were the other option; they would put state
in the Bridge and could confirm an Action the Operator never saw.

**Callbacks return an error.** gobind turns an exception thrown in a Kotlin
callback into the Go error of a method that returns one; in a method without an
error result, the exception would stay pending in JNI. A failed output
callback ends the Run with an error. The calls of one stream come one at a
time. Byte slices cross by reference, so the Bridge copies keys before it uses
them, and the bytes a callback gets are valid only during the call.

## Consequences

- The JSON shapes in `mobile/json.go` are the contract with Kotlin, apart from
  the store's file format; a change to them is a change to the app.
- Kotlin wraps a `Call` in a suspend function once and uses it for every
  network call.
- The Bridge's tests run the real Core over the SSH test server and the fake
  `pult` in `internal/`, which the Core's tests share.
- A panic in a goroutine the Core starts itself (a terminal Run's waiter, the
  keepalive) is out of the Bridge's reach; the Core's own tests cover those.

## Amendment, 2026-11-29: a failed connect carries its cause

A connect whose cause the Core knows fails with one of five more codes:
`unknownHost`, `refused`, `unreachable`, `timeout` and `loginRefused`. Their
`message` is the error as Go gave it, which the app shows below its own
sentence; a failed connect of no known cause stays `internal`. EditMachine
joins the plain calls that only write the app's files (ADR 0007, amendment of
the same date).
