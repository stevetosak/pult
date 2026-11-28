---
status: accepted
date: 2026-11-28
---

# The app is a host of Panels, wired by its own code, in the tosak theme

Pult is the Operator's control center on the phone, not only remote access to
the Machines: the next part planned is the management of the notifications the
tosak cluster sends to Telegram. The app therefore has two levels of modules.
A **Panel** is a top-level part with its own screens (Machines first); a
**Feature** is a tab on a Machine's screen inside the Machines Panel (Actions
and Terminal first). A new Panel is one new Gradle module and a new Feature
one new package in its Panel's module; each is one line in an explicit list,
and neither changes another.

**Panels sit in a Material 3 navigation bar at the bottom**, which stays hidden
while the Machines Panel is the only one. A Home dashboard with a summary card
from each Panel was the other candidate; it would make every Panel supply a
card from the start, and it can still come later as one more Panel. A drawer
hides the Panels behind a menu and suits many more than the few expected.

```kotlin
interface Panel {
    val id: String
    val title: String
    val icon: ImageVector
    fun NavGraphBuilder.graph(nav: NavController)
}

interface Feature {
    val id: String
    val title: String
    val icon: ImageVector
    fun isAvailable(machine: Machine): Boolean = true
    @Composable fun Content(machine: MachineScope)
}
```

**The wiring is the app's own code, not a DI library.** One `AppContainer`
holds what the modules share (the Core, the stream of check banners, the lock
state) and creates the ViewModels through factories. Hilt checks the graph at
compile time and lets a module register itself, but it brings annotation
processing and many annotations for a graph of about three objects; Koin is
light but finds a missing binding only at run time. The explicit lists also
document which parts the app has. When the graph grows to many objects, Hilt
becomes the better choice, and the move is mechanical.

**Gradle has a module for each Panel, not for each Feature:**

```
:app        the lock, the Panel host and its bar, the banner card, AppContainer, the lists
:base       the Panel interface, the theme, components every Panel shares
:bridge     the Core's .aar and its Kotlin wrapper (suspend calls, the error type, JSON models)
:machines   the Machines Panel, the Feature interface, the terminal component,
            and the Features as packages (actions/, terminal/)
```

Dependencies point one way (`:app` → `:machines` → `:bridge`, `:base`), and a
later Panel depends on `:base` only, so the compiler keeps the Panels apart.
The Features share the Machine, the Core and the terminal component, so a
module wall between them would cost more than it gives; a Feature that gains a
dependency of its own can move to its own module later. One module for the
whole app was simpler but left the Panel boundary to discipline alone.

**The theme is the tosak design system's default theme as a Material 3 color
scheme.** The Operator decided on 2026-11-12 that each tosak application keeps
the design system's token names and may supply its own values, with the
landing page's values as the default. Pult takes those values: cool grey paper
and ink, the magenta accent, `ok`, `warn` and `stop` for exit codes and states,
Rethink Sans for text and Spline Sans Mono for commands and output, both
bundled. The light scheme is the landing page's; the dark scheme keeps the
hues with paper and ink swapped, and the system setting chooses. The terminal
keeps a dark scheme of its own. Material You colors from the wallpaper were
the other option; they give Pult no identity and change with the wallpaper.
