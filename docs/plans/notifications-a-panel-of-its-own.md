---
title: "Notifications: a Panel of its own, with an Alarm that rings until it is confirmed"
description: "A second top-level Panel that lists the problems a notification hub reports, shows its pushes on one channel per tier, and sends back a receipt for each; built on Firebase Cloud Messaging, with checks on the phone before Alarms depend on it."
type: plan
status: active
topics: [android, notifications]
---

Alerts reach the Operator in Telegram today, where an important one looks and
sounds like all the others and nothing shows which problems are still open. On
2026-12-12 the Operator decided to move them to Pult, as a part of its own
beside the Machines. It is the first step from remote access to a control
center, so the part is built for more sources than the one it starts with.

The work is split by repository. A hub outside the cluster receives the
alerts, sets their tier, keeps the list and sends the pushes; it and its API
belong to the
[Plan of the cluster's repository](https://github.com/stevetosak/hetzner-cloud-infra/blob/master/docs/plans/notifications-a-hub-outside-the-cluster-and-tiers-in-pult.md).
Pult holds the Panel, the notification channels and the receipts.

## Design

The Panel is a top-level Panel in a Gradle module of its own,
`:notifications`, and one line in the list in `AppContainer`
([ADR 0006](../adr/0006-the-app-is-a-host-of-panels-with-own-code-wiring-and-the-tosak-theme.md)).
It is not a Feature of a Machine: a problem does not belong to one Machine,
and a source need not be a Machine at all. With two Panels the navigation bar
at the bottom shows for the first time.

It lists problems, not messages. A problem is open, confirmed or solved, and
says what is wrong, since when and what to do. The hub sets its tier:

| Tier | On the phone | Channel |
|---|---|---|
| Alarm | Loud, through Do Not Disturb, again and again until it is confirmed in Pult | its own, as an alarm |
| Action | A normal notification, silent at night | its own |
| Info | Only in the list | none, because it never shows a notification |

A spike proved the transport on 2026-12-13: a data message of high priority
over Firebase Cloud Messaging (FCM) reaches Pult while the app is closed,
swiped away or cleared, with Do Not Disturb on and with the phone in deep
sleep, and the notification permission is the only setting it needs. What the
spike found sets these rules; its code is not merged.

- **The app shows each push itself.** The hub sends data messages. A
  notification message is shown without any code of Pult, so it sends no
  receipt and plays an alarm as a normal notification.
- **An Alarm is an alarm twice.** Its channel has the alarm audio usage and
  its notification the alarm category; without the second, Android 16 plays it
  as a normal notification. With both, it passes Do Not Disturb as long as
  that lets alarms through, with no special access for Pult.
- **Pult brings its own sounds**, because the phone's default sound can be
  "None". A channel's sound is fixed when the channel is made, so a new sound
  needs a new channel id.
- **Show first, then the receipt.** The push carries all that the notification
  shows, so nothing is fetched before it. The system can end the process
  seconds after a push, before the receipt has left, so the receipt waits in a
  queue on disk until the hub has accepted it.
- **A receipt says if the push was shown.** A push also arrives when
  notifications are turned off, and nothing is seen then.
- **The hub repeats an Alarm, not the app**, because the app's process can end
  at any time. A repeat has its own push id and the same problem id, replaces
  the notification of that problem and rings again.
- **The list is the truth, a push only points to it.** Pult reads the list when
  the Panel opens. A source is a plain value from the hub, so a new one needs
  no new release, and a tier or state that this version does not know is shown
  and never dropped.

The phone is addressed by its Firebase installation id, since registration
tokens are deprecated.

## Decide

**Done when:** an ADR records the answers below, agreed with the Operator in a
grill, and [CONTEXT.md](../../CONTEXT.md) has the Panel's words.

- [ ] The names: the Panel's title, "problem", and the tiers. **Action** is
      already a command on a Machine, so the tier of that name needs a word of
      its own in Pult's screens and code, whatever the hub sends.
- [ ] The screens: the list with its open, confirmed and solved problems, one
      problem, the login, and the setup check; which Panel opens first.
- [ ] What a locked phone shows: the text of a problem or only its tier, and
      whether an Alarm can be confirmed from its notification or only behind
      Pult's fingerprint lock.
- [ ] How loud an Alarm is: one sound for each push, or a sound that goes on
      until the notification is touched.
- [ ] Where the hub's client lives: Kotlin in `:notifications`, or the Go Core
      behind the Bridge. ADR 0006 expects a later Panel to need `:base` only;
      ADR 0001 puts the app's logic in Go. The receipt runs in a process
      without a screen, which speaks for Kotlin.
- [ ] How the Firebase values reach a build. They are no secret, but this
      repository does not hold them, and a published APK shows them to anyone.
      A build without them has to work, with the push turned off. The hub's
      address is not built in: the Operator enters it at the login.

## The Panel without the hub

Nothing in this part needs the hub's API; a fake of it in the tests and a test
sender stand in.

**Done when:** in a debug build on the phone, a test push for an Alarm rings
with Do Not Disturb on, one for an Action shows on its own channel, and a
receipt whose process was ended before it was sent arrives later, once,
without Pult being opened; the bar switches between the two Panels and is gone
while the terminal has the keyboard; and the app's CI builds without the
Firebase values.

- [ ] The module `:notifications` with the Panel and its line in
      `AppContainer`. The compiler keeps it apart from `:machines`.
- [ ] The navigation bar with two Panels: it hides while a screen asks for the
      whole height, which only the Machine's screen knows today, so that the
      terminal loses no line to it.
- [ ] One channel each for Alarm and Action, with Pult's own sounds, and the
      request for the notification permission at the place where its reason is
      seen.
- [ ] The push service: it reads the push, shows it, replaces an earlier one
      of the same problem, and takes the notification away once the problem is
      confirmed or solved. It works while Pult is locked and starts no SSH
      connection.
- [ ] The receipt queue: a receipt is on disk before it is sent, is tried at
      once and again when there is a network, and leaves the queue only when
      the hub has accepted it. A receipt sent twice does no harm. WorkManager
      is the first candidate; whether the phone's system lets it run for an app
      that was cleared is not known, so this step proves it, and a receipt left
      over also goes with the next push and the next start.
- [ ] The setup check: one line for each thing that would keep an Alarm
      silent, with a button to the page that repairs it. It covers the
      notification permission, each channel's state and sound, the alarm
      volume, and "Pause app activity if unused", which takes permissions from
      an app that is not opened for months. The Panel shows a mark while a
      line is open. Autostart and the battery exception are not in it, because
      the spike arrived without them; a check below can bring them back.
- [ ] A tap on a notification opens its problem, after the fingerprint lock.

## The Panel with the hub

This part waits for the Decision page of the hub, which fixes the paths, the
names and the login. Pult has told it what it needs: a login for one
installation that can be revoked alone and works without a screen; the
registration of the installation id with the state of the setup check; the
list; the confirmation; a receipt that may come late or twice; and in each
push its ids, tier, state and text, and whether it may make a sound.

**Done when:** on the phone, a test Alarm from the hub rings, repeats, stops
when it is confirmed in Pult, and shows as solved when its source says so; the
hub has the receipt of each push; and a login revoked at the hub ends the
access of that installation only.

- [ ] The login and the registration: the Operator enters the hub's address
      and a secret once, and Pult keeps what it gets in return under a key of
      the Android Keystore. The registration goes again at each start and when
      the installation id changes.
- [ ] The list from the hub, with the last one kept for a phone without a
      network and its age shown.
- [ ] The confirmation, which tells the Operator when it did not reach the
      hub, since the Alarm then goes on.
- [ ] The receipts to the hub.

## Checks on the phone

The spike ran a debug build for one evening. These are the cases it left open,
so no Alarm should rest on Pult alone before they have run. A loud check is
agreed with the Operator and runs in the day.

**Done when:** each check below has run on the release build, with at least
ten pushes to an app proven closed where it counts pushes, and has either
passed or led to a line in the setup check or a change agreed with the hub's
side; and the result is given to the hub's side.

- [ ] The release build itself: installed from a GitHub Release, it receives,
      shows and confirms a push while it is closed.
- [ ] The sound of an Alarm while the phone is in deep sleep. The spike heard
      it on a locked phone and saw silent pushes arrive in deep sleep, but not
      both at once.
- [ ] A whole night, the phone untouched and off the charger, with silent
      pushes spread over it.
- [ ] Mobile data only, with Wi-Fi off.
- [ ] The phone's battery saver on.
- [ ] A restart with Pult not opened after it, before and after the first
      unlock of the phone.
- [ ] "Pause app activity if unused": whether the app reads its state, whether
      the button opens the right page, and that it stays off.

## Not in this Plan

Starting an Action on a Machine from a problem comes later, after the hub has
proven itself. One Panel does not depend on another, so it will need a small
contract in `:base` that the app connects, and the pin and confirm steps of
the Machines Panel still apply. Until then a problem may carry a reference to
an Action that Pult ignores. Further sources are the hub's work, and need
nothing from Pult.
