---
title: "UI and UX polish: the app reads and works well on a phone"
description: "A pass over the screens of the Pult app, after the first version, to find and fix what makes them slow, cramped or unclear on a phone."
type: plan
status: proposed
topics: [android, ui]
---

The first version of the app was built screen by screen against its Plan, and
each screen was checked for function, not for how it reads and feels on a
phone. Its first tests on the phone already showed faults of that kind: with
the keyboard open, the terminal shows about nine lines, because the Machine
screen's title bar and tab row stay; and the terminal font has no Nerd Font
glyphs, so the icons of a shell prompt show as boxes. The work waits until the
first version is released, so that the pass covers every screen at once and
not each screen as it lands. It comes back when the Operator takes it on.

## Collect and decide

**Done when:** a list of the UI and UX faults of every screen, each with a
decision (fix, or leave and why), is agreed with the Operator.

- [ ] Walk every screen on the phone (the Machines, Add Machine, the host key
      dialog, the Actions tab with its sheet, form, Pin dialog and history,
      the Shell and a terminal Run) and list what is slow, cramped or unclear.
- [ ] Decide in a grill which faults to fix, starting from the terminal height
      with the keyboard open and the prompt glyphs.

## Fix

**Done when:** every fault marked "fix" is fixed, and on the phone the
Operator sees each fix.

- [ ] Fix the faults, in the order the grill set.
