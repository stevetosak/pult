---
status: accepted
date: 2026-12-13
---

# The Alerts Panel shows what is wrong now and takes its state only from the hub

Pult's second Panel replaces a chat in which an important message looks and
sounds like all the others, and in which nothing shows what is still wrong. A
hub outside Pult collects the reports, keeps the list and sends the pushes,
over Firebase Cloud Messaging (FCM). The Panel was decided in a grill on
2026-12-13; its screens and steps are in its
[Plan](../plans/notifications-a-panel-of-its-own.md), and this page holds the
choices behind them.

**There are two kinds of item, a Problem and a Notice.** A Problem is something
wrong that a Source reported; it is open, confirmed or solved, and only its
Source solves it. A Notice, such as a deploy, is good to know and needs
nothing: it is never confirmed, never counts as open and goes away with age.
One kind with a quiet tier for the rest was the first design, but then "open"
would also count what needs nobody, and it must always mean that something is
wrong now. Each kind has its own tab, Problems first. One scroll with sections
was ruled out because the Notices push the rest away, and one list with
filters because it is a chat again.

**The Panel is called Alerts, and a Problem is an Alarm or a Warning.** An Alarm
asks the Operator to act now, a Warning to act soon. The hub calls the second
tier "action", a word that in Pult already means a command on a Machine, so
Pult shows its own word whatever the hub sends. "Alert" is the title of the
Panel and never the name of one item, since it would not say which of the
three is meant.

**A Problem is confirmed on its own screen, with one tap.** To confirm says "I
have seen it", so the button stands where what is wrong and what to do are
read, and not on the rows of the list. "Confirm all" is for an outage that
opens several Problems at once: it shows their titles, asks once, and confirms
only the ones it showed, so a Problem that arrives in between stays open.
There is no undo. A confirmed Problem is not gone: until it is solved, it
stays in the list in a group of its own and is named each morning.

**Only the hub's answer changes a state.** Until the hub has accepted a
confirmation, the screen says "Confirming…"; when it does not arrive, the
screen says "Not confirmed, the Alarm goes on" and offers Retry. A
confirmation is never queued for later, because the phone would then show an
Alarm as confirmed while the hub still repeats it. A receipt is queued, since
it reports a push that has already come and loses nothing by being late.

**Machines stays the first Panel, and the bar carries a badge.** Pult always
opens on Machines, and a tap on a notification opens its Problem directly.
Alerts as the first Panel would cost one more tap for each Action, and a first
Panel that changes with the state leads to wrong taps. The badge shows from
Machines that something is wrong: it counts the open Problems, not the
confirmed ones, and is red while an Alarm is open and yellow with only
Warnings. Pult therefore reads the list when the app opens, not only when the
Panel does. The bar shows only on the first screen of each Panel, so the
terminal loses no line to it and no screen has to ask for the space; a Shell
and a Run go on when their screen is left, so going back to the bar costs
nothing.

**A locked phone shows which Problem it is, and can confirm it.** The
notification shows the title, the tier, the Source and since when, also on the
lock screen. What is wrong in detail and what to do show only inside Pult,
behind its lock. The notification's Confirm button needs the phone's unlock
and not Pult's own lock (ADR 0007), because a confirmation gives no access to a
Machine. Android has such a protected button from version 12 on, so on Android
11 the notification has none. The notification goes away only when the hub has
accepted the confirmation.

**An Alarm sounds for about 30 seconds with each push, and the hub repeats the
push.** The app cannot repeat an Alarm itself, because the phone can end its
process at any time. Android's insistent flag, which plays the sound until the
notification is touched, was left out; it is a small change if a real Alarm
does not wake the Operator. A Warning has a short sound and obeys Do Not
Disturb. A confirmed Problem does not ring again. In its place the hub sends
one summary at the end of each night, as a Warning, which names the Problems
that are not solved, and sends none when there are none.

**The hub's client is Kotlin, inside `:alerts`.** The module depends on neither
the Core nor the Bridge. Receipts and confirmations run in a process that a
push started, without a screen, and the Core has nothing to give them. The
rule for later Panels follows from this and narrows
[ADR 0001](0001-a-go-core-behind-kotlin-and-compose-screens.md): logic goes in
the Core when it uses SSH or shares a format with a Machine, and any other
Panel keeps its logic in its own module. The client is Android's
`HttpURLConnection` behind one small interface. OkHttp was the other
candidate, but about six calls do not need it, and it would be a change in one
file later. JSON is read with kotlinx.serialization, which the app has
already, and WorkManager is the choice for a receipt that waits, once it is
proven on the phone.

**The Firebase values come from the hub at the login.** The hub answers the
login with the four values of the app that logs in: the project id, the app
id, the sender number and the API key. Pult stores them and sets them at run
time, so the repository, CI and the published APK hold none of them, and an
app without a login simply gets no push. The usual way, a
`google-services.json` in the repository, was ruled out because it names the
project and this repository is public. One thing is not proven yet: that Pult
sets the stored values before it handles a push to the closed app. The first
step of the build proves it on the phone; if it fails, CI builds the values in
from GitHub secrets, and the APK then shows them to anyone who opens it.

## Consequences

- The hub's API has the two kinds of item, gives the Firebase values at the
  login, and sends the morning summary. What else Pult needs from it is in the
  Plan.
- The title of a Problem shows on a locked phone, so it must make sense alone
  and hold nothing that a person nearby should not read.
- Without a network nothing can be confirmed, and an Alarm goes on until the
  phone reaches the hub.
- `:app` learns one more thing about a Panel, its badge; ADR 0006 has the
  amendment.
- Pult has logic in two languages. The rule above says which one a new Panel
  uses, so it is not decided again for each.
