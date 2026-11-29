---
title: "UI and UX polish: the app reads and works well on a phone"
description: "A pass over the screens of the Pult app, after the first version, to find and fix what makes them slow, cramped or unclear on a phone."
type: plan
status: done
topics: [android, ui]
---

The first version of the app was built screen by screen against its Plan, and
each screen was checked for function, not for how it reads and feels on a
phone. Its first tests on the phone already showed faults of that kind: with
the keyboard open, the terminal shows about nine lines, because the Machine
screen's title bar and tab row stay; and the terminal font has no Nerd Font
glyphs, so the icons of a shell prompt show as boxes. The work waited until
the first version was released, so that the pass covers every screen at once
and not each screen as it lands.

## Collect and decide

**Done when:** a list of the UI and UX faults of every screen, each with a
decision (fix, or leave and why), is agreed with the Operator.

- [x] Walk every screen on the phone (the Machines, Add Machine, the host key
      dialog, the Actions tab with its sheet, form, Pin dialog and history,
      the Shell and a terminal Run) and list what is slow, cramped or unclear.
- [x] Decide in a grill which faults to fix, starting from the terminal height
      with the keyboard open and the prompt glyphs.

The walk on the phone, in dark and light mode, found 35 faults across the
theme, the terminal, the Machines list, the host key dialog, the Actions tab,
the Pin dialog and the Remove dialog. The grill marked all of them "fix" and
merged them into the steps of the next part. Two things stay as they are: the
wait of a failed connect to an unknown host, which is the resolver's timeout,
and the system status bar while the terminal has the keyboard, which keeps the
clock and the battery in sight. Two choices protect what the Pin dialog is
for: a new Action is still confirmed one by one at its first tap, because a
"confirm all" would make the check a habit, as a one-tap trust of a new host
key would (ADR 0007); and a long line of a script wraps instead of scrolling
sideways, so no change hides off the screen. Command output stays in memory
only, so the history can show it while the app runs but never writes it to
disk.

## Fix

**Done when:** every step below is merged, and on the phone the Operator sees
each fix.

The steps run in this order, each on its own branch. The theme comes first so
that every later check shows the final colours, and the title bar slot comes
before the terminal's focus mode, which uses it. The phone checks come in
three batches, after the terminal (steps 1–4), after the Actions and the Pin
dialog (steps 5–7), and at the end, so that each batch needs one install.

- [x] The theme covers every colour slot: every slot of the Material 3 scheme
      comes from the tosak tokens, so no baseline purple shows; an unselected
      tab uses onSurfaceVariant; the extra keys and the Secret field always
      take the terminal's dark colours; the terminal draws the ink
      background, not black. In the light scheme, the accent and the state
      colours used as text take darker variants of the same hue (accent
      #C50677, ok #007731, warn #935700, stop #C52201, each 5:1 or more on
      paper-2), fills keep the bright tokens, and the app still follows the
      system setting. Remove and Hang up use the stop colour.
- [x] A Feature fills the title bar: the Feature interface gets a slot for
      title bar actions, shown while its tab is selected; the Actions tab
      puts History there and its chip row goes, the Terminal tab puts the
      Shell's hang-up there and its header row goes; the tabs show text only.
      The history and terminal icons are Material Symbols vector files in
      `:base`, not the extended icon library. An amendment to ADR 0007
      records the slot.
- [x] The terminal takes the screen while the keyboard is open: the Machine
      screen hides its title bar and tab row while the selected Feature asks
      for the whole screen, and the Terminal tab asks for it while the
      keyboard is open; Back closes the keyboard and the bars come back. A
      terminal Run's screen covers the title bar too, so it has one title
      row. A Feature asks through one member of its interface, so a later
      Feature can use it.
- [x] The terminal fits the phone: a terminal opens only after its component
      reports its first size (with a short timeout), so a program that reads
      the size once at its start, as pinentry does, draws to fit, and the
      cause is proven before the change. The Secret field opens on demand
      from a Secret key in the extra keys row and closes after it sends, the
      same on the Shell and on a terminal Run; Pult cannot see when the
      Machine asks for a password, so the field never opens by itself. The
      extra keys share one row with no scroll (Esc, Tab, Ctrl, ← ↑ ↓ →,
      Secret). An ended terminal Run's bar shows an icon and "Ended · exit N"
      in the state colour, Run again and a filled Close, and the terminal's
      content stays. The Typeface falls back from Spline Sans Mono to Symbols
      Nerd Font Mono (Nerd Fonts v3.5.1, with its sha256 and the licence
      notices in the repo), so a prompt's powerline arrow and icons fit their
      cells while the theme's mono font stays.
- [x] The Action list reads cleanly: each group is one rounded container
      with dividers between its rows, History the same; a row without a
      description is one line; a terminal Action shows a terminal icon; a new
      or changed Action shows a small mark in the warn colour and keeps its
      description, and its first tap still opens the Pin dialog; the list
      reloads by pull to refresh and when the app comes back to the front.
- [x] A Run's result can be used again: the output sheet offers Run again
      (through the form, the pin and the confirm steps) and Copy, and fits
      its content; a History row opens its output while the app's process
      still holds it, and says "Output not kept" otherwise.
- [x] The Pin dialog shows every part plainly: it is a full-screen dialog;
      the Run script has a line-number column and a wrapped part is indented
      under its line; a diff marks lines with "−" or "+" on a light red or
      green background, with no strike through, and marks the changed words
      of a line pair stronger (own code, the same longest common subsequence
      as the line diff, over words); the changed fields come first; Title,
      Group, Kind and Confirm use the text font, and each Parameter has its
      own line.
- [x] The Machines guide the first steps and can be edited: the empty list
      has an "Add a Machine" button; a Machine's row marks an open Shell or a
      terminal Run that goes on; Add Machine focuses Name, its last field's
      keyboard action is Go, its button shows progress, the keyboard closes
      on send, and a field's example is supporting text, not a placeholder.
      A Machine's name, address and user can be edited from the ⋮ menu and
      from the failed-connect screen; the trusted key and the Action pins
      stay, because the host key check still stops another system (an
      amendment to ADR 0007 records this). A failed connect shows a plain
      sentence for the usual causes (unknown host, refused, no route,
      timeout, login refused; a code from the Core) with the raw error below
      it, and Edit beside Retry.
- [x] A fingerprint reads in groups: the host key dialog shows the hash in
      groups of four characters that break only between groups, and
      `pult host-key` prints the same groups below its standard line; the
      hint names `sudo "$(command -v pult)" host-key`, which works on every
      Machine: sudo's secure_path leaves out `~/.local/bin`, where pult
      installs, so `sudo pult host-key` would not find it.

The Operator saw every fix on the phone in the three checks, on the debug
build: the terminal steps after step 4, the Actions, the output and the Pin
dialog of a new and a changed Action after step 7, and the Machines and the
host key dialog after step 9, whose groups matched those of
`pult host-key` on the laptop.
