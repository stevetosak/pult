---
status: accepted
date: 2026-11-28
---

# The Machines Panel runs on one tap and asks only where it must

The Operator's goal for Pult was to run a frequent task "with one tap", and the
reason for its pins is that an Action changed on a Machine never runs before
the Operator sees it. The Machines Panel weighs these two against each other at
each step; the screens were decided in a grill from the sketches of 2026-11-27.

```
Machines ── [+] ──► Add Machine ──► Host key dialog
  │ tap a Machine
  ▼
Machine "laptop"           ⋮ History · Remove
[Actions] [Terminal]       └─ Terminal tab: the Shell
  │ tap an Action
  ├─ new or changed ──► Pin dialog
  ├─ Kind output ─────► Run sheet: form, confirm, output and exit code
  └─ Kind terminal ───► Terminal Run screen: extra keys, Secret field
```

**One tap runs an Action that needs nothing more.** An Action with no
Parameters and no `confirm` starts at once and its Run sheet opens on the
streaming output. An Action with Parameters opens the sheet on its form,
filled with the defaults of the Action file and not with the last Run's values,
so a value never comes back unseen. `confirm: true` asks in the sheet. A
terminal Action opens its own full screen, after a small form when it has
Parameters. Opening the sheet first for every Action would have cost the
one-tap goal where `confirm` already marks the Actions a wrong tap can hurt.

**A changed Action is shown as a diff.** The Core keeps the confirmed Action
beside its pin, so the Pin dialog marks each changed field and shows the `run`
text as a line diff; a new Action is shown whole. A dangerous edit can be one
word in a long command, which a whole-Action view leaves the Operator to find.
The confirmed Action holds no secret: Parameters are never passwords, and the
command is on the Machine already.

**A changed host key has no button that trusts it.** The first connection
shows the algorithm and fingerprint, with a hint on reading it on the Machine,
and offers Trust or Cancel. A later change stops the Machine with both
fingerprints, and the only way on is to remove the Machine and add it again,
which also clears its Action pins: a new key often means a new system, whose
Actions are seen again. A one-tap "trust the new key" would turn the alarm into
a habit.

**A Run belongs to the app, not to its screen.** An output Run goes on when its
sheet closes, and a mark on its row brings the sheet back; a terminal Run or
the Shell asks before it hangs up. There is no foreground service in the first
version, so Android can end the Runs when it stops the app in the background;
the Core writes a Run when it starts and completes it when it ends, so such a
Run reads "ended with the app" in the history instead of missing. A foreground
service that keeps the process alive is kept for later, when a real Run is lost
to it.

**A check banner is a card with an Open button, never an automatic link.** A
login held for a Tailscale SSH check shows, over any screen, the Machine, the
banner, the link's host in plain text and an Open button for an `https` link;
the waiting call offers Cancel, and the card closes when the login goes on. An
app that opens a link a remote system sent, without a tap, was rejected even
for a pinned Machine.

**The fingerprint lock asks at every cold start and after more than one minute
in the background.** The minute lets the browser round trip of a check pass
without a new scan; a phone put down with Pult open locks at the next use. The
lock accepts a strong biometric or the phone's PIN, and Runs go on behind it.
Locking on every return to the app would cost a scan for each check.

**The history offers "Run again" through the normal path.** Its rows show the
Action, the Parameters, the start, the duration and the exit code or fault; Run
again opens the form filled with that Run's values, and the pin and confirm
steps still apply. It never runs at once.

## Amendment, 2026-11-28: the history is in the Actions tab

The history moved from the Machine's ⋮ menu to a History view in the Actions
tab. Its Run again opens the Actions' own form and passes their pin and confirm
steps, and the menu belongs to the Machine's screen, which no Feature changes;
a menu item there would have tied that screen to one Feature. The output Runs
live in one holder for the app's process, given to the Actions Feature in
`AppContainer`, so a Run goes on when the Machine's screen closes as well as
its sheet. Values are never checked in Kotlin: the Core's refusal of a value
carries the Parameter's name, and the form shows it at that field.

## Amendment, 2026-11-28: a debug build allows screenshots

A debug build does not set `FLAG_SECURE` on the terminal and Secret field
screens; `SecureScreen` reads the app's debuggable flag at run time, so the
release build cannot lose the block through a build setting. A tester can then
capture those screens with `adb screencap` while the app is debugged. The cost
is that terminal output can reach such captures in a debug build; the Secret
field stays a masked password field. A release build blocks screenshots as
before.

## Amendment, 2026-11-29: a Feature fills the title bar

The way into the History moved from a row of chips in the Actions tab to a
toggle in the Machine screen's title bar, and the Shell's hang-up moved there
from a header row of its own. The Feature interface has a slot for title bar
actions, which the screen shows while that Feature's tab is selected, before
its own menu. The amendment of 2026-11-28 kept the History out of the menu
because a menu item would tie the screen to one Feature; the slot keeps that
rule, since the screen calls the selected Feature's slot and knows none of
them. The tabs show their names only, which two tabs need, and the row is a
third shorter. Each of the two rows took about 6% of the screen's height above
the list or the terminal.

## Amendment, 2026-11-29: the history opens the output the app still holds

A Run of the history opens its output while the app's process still holds it,
and says "Output not kept" otherwise. The output stays in memory only: the
holder of the output Runs keeps the output of the newest 20 Runs, each at most
100 000 characters, and nothing writes it to disk, because a command's output
can hold what the Operator would not keep on the phone. A row finds its output
by the Run's id in the history, which the Core gives through the Bridge's
`Output.Started` before the command starts; matching a row by its Action,
values and start time could open the output of another Run. A terminal Run
keeps no output, so its row always says "Output not kept". The output sheet
offers Copy, and Run again through the form, the pin and the confirm steps.

## Amendment, 2026-11-29: an edited Machine keeps its pins

A Machine's name, address and user can be edited, from the ⋮ menu of its
screen and from a failed connect. The host key pin and the Action pins stay.
Removing a Machine clears them because a changed key often means a new system;
an edit does not need that, since at another address the pinned key still
stops a system that is not the Machine, with the screen of a changed key. A new
address or user closes the connection, so that the next use logs in with the
new values; a new name keeps it. Add Machine still saves before it connects,
and a typo in the address is corrected by Edit instead of by removing the
Machine and adding it again.

A failed connect shows a plain sentence for each cause the Core tells apart (an
unknown host, a refused connection, no route, no answer in time and a refused
login), the error as it came below it, and Edit beside Retry. The cause crosses
the Bridge as an error code. x/crypto/ssh has no error type for a refused
login, and a server that offers only the "none" login closes the connection
when it refuses, so a handshake that passed the host key check and then ended,
other than by a fault of the network, counts as a refused login.

The Machines list marks a Machine with an open Shell or a terminal Run that
goes on. It asks each Feature through one member of the Feature interface, so
the list knows none of them and a later Feature can mark its own work.

## Amendment, 2026-11-29: a fingerprint is compared in groups

The host key dialog and the screen of a changed key show the hash of a
fingerprint in groups of four characters, and a line wraps only between
groups; `pult host-key` prints the same groups below its standard line. The
Operator compares the phone and the Machine group by group instead of along
one string of 43 characters, which a wrap at any character made hard to read.
The groups come from one Go package, which the Bridge uses for the key it
sends and the machine command for what it prints, so the two sides cannot
group differently. The hint runs `sudo "$(command -v pult)" host-key`, which
reads the keys of Tailscale SSH (root only) as well as those of OpenSSH, and
finds pult in `~/.local/bin`, which sudo's secure_path leaves out.
