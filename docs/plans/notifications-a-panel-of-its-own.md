---
title: "Notifications: a Panel of its own, with an Alarm that rings until it is confirmed"
description: "The Alerts Panel: it lists the Problems and Notices that a hub reports, shows its pushes on one channel for Alarms and one for Warnings, and sends back a receipt for each; built on Firebase Cloud Messaging, with checks on the phone before Alarms depend on it."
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
reports, sets their tier, keeps the list and sends the pushes; it and its API
belong to the
[Plan of the cluster's repository](https://github.com/stevetosak/hetzner-cloud-infra/blob/master/docs/plans/notifications-a-hub-outside-the-cluster-and-tiers-in-pult.md).
Pult holds the Panel, the notification channels and the receipts.

## Design

The Panel is called Alerts. It is a top-level Panel in a Gradle module of its
own, `:alerts`, and one line in the list in `AppContainer`
([ADR 0006](../adr/0006-the-app-is-a-host-of-panels-with-own-code-wiring-and-the-tosak-theme.md)).
It is not a Feature of a Machine: a Problem does not belong to one Machine,
and a Source need not be a Machine at all. With two Panels the navigation bar
at the bottom shows for the first time.
[ADR 0008](../adr/0008-the-alerts-panel-shows-what-is-wrong-now-and-takes-its-state-only-from-the-hub.md)
has the choices behind the Panel and their reasons, and
[CONTEXT.md](../../CONTEXT.md) its words.

It lists what is wrong, not messages. A Problem is open, confirmed or solved,
and says what is wrong, since when and what to do. A Notice is only good to
know and has no state. The hub sets the tier:

| Item | The hub's tier | On the phone | Channel |
|---|---|---|---|
| Problem: Alarm | alarm | A sound of about 30 seconds, through Do Not Disturb, again with each repeat from the hub until it is confirmed | its own, as an alarm |
| Problem: Warning | action | A normal notification with a short sound, which obeys Do Not Disturb; the hub says if it may sound at night | its own |
| Notice | info | Only in the list | none, because it never shows a notification |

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
  queue on disk until the hub has accepted it. A confirmation never waits in a
  queue.
- **A receipt says if the push was shown.** A push also arrives when
  notifications are turned off, and nothing is seen then.
- **The hub repeats an Alarm, not the app**, because the app's process can end
  at any time. A repeat has its own push id and the same Problem id, replaces
  the notification of that Problem and rings again. About every 5 minutes is
  the wish; the hub's side sets it.
- **The list is the truth, a push only points to it.** Pult reads the list when
  the app opens, so that the badge is right before the Panel opens. A Source is
  a plain value from the hub, so a new one needs no new release, and a tier or
  state that this version does not know is shown and never dropped.

The phone is addressed by its Firebase installation id, since registration
tokens are deprecated. There is one hub and one login.

## Decide

**Done when:** an ADR records the answers below, agreed with the Operator in a
grill, and [CONTEXT.md](../../CONTEXT.md) has the Panel's words.

- [x] The names: the Panel is Alerts; its items are Problems, each an Alarm or
      a Warning, and Notices. Warning is Pult's word for the hub's tier
      "action", because **Action** is already a command on a Machine.
- [x] The screens: two tabs for Problems and Notices, one Problem, the login,
      the setup check and the Hub page. Machines opens first, and the bar shows
      only on the first screen of each Panel, with a badge for Alerts.
- [x] What a locked phone shows: the title, the tier, the Source and since
      when, with a Confirm button that needs the phone's unlock.
- [x] How loud an Alarm is: one sound of about 30 seconds for each push, and
      one summary each morning in place of a confirmed Problem that rings
      again.
- [x] Where the hub's client lives: Kotlin in `:alerts`, without the Core.
- [x] How the Firebase values reach the app: the hub gives them at the login.
      The build is the fallback, if the first step of the next part fails.

The grill ended on 2026-12-13. The answers and their reasons are in
[ADR 0008](../adr/0008-the-alerts-panel-shows-what-is-wrong-now-and-takes-its-state-only-from-the-hub.md),
with amendments to ADR 0001 and ADR 0006.

## The Panel without the hub

Nothing in this part needs the real hub. A stand-in on the laptop answers the
login and the other calls, a test sender sends the pushes, and the tests use a
fake behind the client's interface. The paths and names of the stand-in are
not the hub's, so they stay in that one client.

**Done when:** in a debug build on the phone, against the stand-in, 10 of 10
pushes reach the closed app with the Firebase values from the login, or that
proof has failed and CI builds them in; a test push for an Alarm rings for its
30 seconds with Do Not Disturb on, and one for a Warning shows on its own
channel; a Problem is confirmed from its screen and from its notification, and
a confirmation that does not reach the stand-in says so; a receipt whose
process was ended before it was sent arrives later, once, without Pult being
opened; the bar with its badge shows on the first screens of the two Panels and
on no other; and the repository holds no Firebase value.

- [ ] First, the proof that Firebase values set at run time reach a closed app.
      The stand-in answers the login with the four values (project id, app id,
      sender number, API key), Pult stores them and sets them with
      `FirebaseOptions.Builder` before a push is handled, and 10 of 10 pushes
      arrive, each at an app proven closed. If they do not, CI builds the
      values in from GitHub secrets, a build without them works with the push
      turned off, and the hub's side hears that its login need not carry them.
- [ ] The module `:alerts` with the Panel and its line in `AppContainer`. It
      depends on `:base` only, so the compiler keeps it apart from `:machines`
      and from the Core. The hub's client is one small interface over
      `HttpURLConnection` and kotlinx.serialization.
- [ ] The Core opens only when a screen needs it. `AppContainer` opens it at
      each start of the process today, so each push to the closed app would
      open it too. The memory of a process that a push started is measured
      before and after the change.
- [ ] The navigation bar with two Panels: it shows only on the first screen of
      each Panel, and the app always opens on Machines. The Panel interface
      gets the badge. That of Alerts counts the open Problems, not the
      confirmed ones, red while an Alarm is open and yellow with only
      Warnings; it is "!" while the setup card shows and no Problem is open.
      The list is read when the app opens.
- [ ] The first screen with two tabs. Problems is always first and has the
      groups Open, "Confirmed, not solved" and Solved, which is folded; in each,
      Alarms stand before Warnings, then the newest first. A row shows the
      title, the tier, the Source and since when, and has no button. Notices
      is a plain list, newest first, without groups or buttons, where an item
      can say "over since". The foot says when the list was updated; an empty
      list says "No open Problems" with that time, and without a network how
      old it is.
- [ ] One Problem on a full screen: title, tier, state, Source, since when,
      what is wrong and what to do. Confirm is there, one tap with no question;
      the screen then says "Confirming…", and either the new state or "Not
      confirmed, the Alarm goes on" with Retry. The texts come from other
      systems and show as plain text; a link is `https` only, shows its host
      and opens on a tap.
- [ ] Confirm all, above the Open group from two Problems on: it shows the
      titles, asks once, and confirms only the ids it showed.
- [ ] One channel each for Alarm and Warning, with Pult's own sounds: about 30
      seconds for an Alarm, a short one for a Warning.
- [ ] The push service: it reads the push, shows it with the title, the tier,
      the Source and since when, also on the lock screen, replaces an earlier
      one of the same Problem, and takes the notification away once the Problem
      is confirmed or solved. It works while Pult is locked and starts no SSH
      connection.
- [ ] The Confirm button in the notification. It needs the phone's unlock
      (`setAuthenticationRequired`, Android 12 and later; Android 11 shows no
      button) and not Pult's lock, and works from a process without a screen.
      The notification goes away only when the hub has accepted the
      confirmation; else it says "Not confirmed, the Alarm goes on".
- [ ] A tap on a notification opens its Problem, after Pult's lock.
- [ ] The receipt queue: a receipt is on disk before it is sent, is tried at
      once and again when there is a network, and leaves the queue only when
      the hub has accepted it. A receipt sent twice does no harm. WorkManager
      is the choice; whether the phone's system lets it run for an app that was
      cleared is not known, so this step proves it first, and a receipt left
      over also goes with the next push and the next start.
- [ ] The login screen, which is all that the Panel shows without a login: the
      hub's address and the secret, both pasted. The field of the secret is
      masked, and the screen blocks screenshots. A QR code was ruled out: it
      needs a scanner library and puts the secret on another screen.
- [ ] The setup check: one line for each thing that would keep an Alarm
      silent, with a button to the page that repairs it. It covers the
      notification permission, each channel's state and sound, the alarm
      volume, and "Pause app activity if unused", which takes permissions from
      an app that is not opened for months. It opens after the login, and the
      notification permission is asked for there and not at the first start.
      Later a card on top of the Problems tab shows only while a line is open,
      with Repair. Autostart and the battery exception are not in it, because
      the spike arrived without them; a check below can bring them back.
- [ ] The Hub page in the menu of Alerts: the hub's address, the last contact,
      all lines of the setup check, "Send a test Alarm" and Log out.

## The Panel with the hub

This part waits for the Decision page of the hub, which fixes the paths, the
names and the login. Pult has told it what it needs: a login for one
installation that can be revoked alone, works without a screen and answers
with the Firebase values of the app that logs in; the registration of the
installation id with the state of the setup check; the list, with the kind of
each item; the confirmation, also from a process without a screen; a receipt
that may come late or twice; a test Alarm; a summary each morning; and in each
push its ids, tier, state, title, Source and start, and whether it may make a
sound.

**Done when:** on the phone, a test Alarm asked for on the Hub page rings,
repeats and stops when it is confirmed in Pult; a Problem shows as solved when
its Source says so; the morning summary names the Problems that are not solved;
the hub has the receipt of each push; and a login revoked at the hub ends the
access of that installation only.

- [ ] The login and the registration: the Operator enters the hub's address
      and a secret once, and Pult keeps what it gets in return under a key of
      the Android Keystore. The registration goes again at each start and when
      the installation id changes.
- [ ] The Firebase values from the hub's answer to the login, chosen by the
      package name, since the release and the debug app have different ones.
      This step falls away if the proof in the part above failed.
- [ ] The list from the hub, with the last one kept for a phone without a
      network and its age shown.
- [ ] The confirmation, from the Problem's screen, Confirm all and the
      notification. It tells the Operator when it did not reach the hub, since
      the Alarm then goes on.
- [ ] The receipts to the hub.
- [ ] The test Alarm: the button on the Hub page asks the hub for a real Alarm,
      which comes to this installation over the full path.
- [ ] The morning summary: one push from the hub at the end of the night that
      names the open and the confirmed Problems that are not solved, on the
      Warnings' channel. It does not come when there are none.

## Checks on the phone

The spike ran a debug build for one evening. These are the cases it left open,
with two that the grill added, so no Alarm should rest on Pult alone before
they have run. A loud check is agreed with the Operator and runs in the day.

**Done when:** each check below has run on the release build, with at least
ten pushes to an app proven closed where it counts pushes, and has either
passed or led to a line in the setup check or a change agreed with the hub's
side; and the result is given to the hub's side.

- [ ] The release build itself: installed from a GitHub Release, it receives,
      shows and confirms a push while it is closed.
- [ ] The sound of an Alarm while the phone is in deep sleep. The spike heard
      it on a locked phone and saw silent pushes arrive in deep sleep, but not
      both at once.
- [ ] Whether the sound of about 30 seconds plays to its end when the phone
      ends Pult's process while it plays.
- [ ] The Confirm button on the locked phone: whether the phone's own system,
      which changes Android in many places, asks for the unlock and then
      confirms, also when Pult is closed.
- [ ] A whole night, the phone untouched and off the charger, with silent
      pushes spread over it.
- [ ] Mobile data only, with Wi-Fi off.
- [ ] The phone's battery saver on.
- [ ] A restart with Pult not opened after it, before and after the first
      unlock of the phone.
- [ ] "Pause app activity if unused": whether the app reads its state, whether
      the button opens the right page, and that it stays off.

## Not in this Plan

Starting an Action on a Machine from a Problem comes later, after the hub has
proven itself. One Panel does not depend on another, so it will need a small
contract in `:base` that the app connects, and the pin and confirm steps of
the Machines Panel still apply. Until then a Problem may carry a reference to
an Action that Pult ignores. Further Sources are the hub's work, and need
nothing from Pult.
