package net.tosak.pult.machines

import net.tosak.pult.bridge.ConnectFault

/**
 * The plain sentence of a failed connect: what went wrong and what to check.
 * The screen shows the error as it came below it. [user] is the Machine's.
 */
fun ConnectFault.sentence(user: String): String = when (this) {
    ConnectFault.UnknownHost -> "Pult could not find this address. Check the address, and that Tailscale is on."
    ConnectFault.Refused -> "The Machine refused the connection. Check the port, and that Tailscale SSH runs on the Machine."
    ConnectFault.Unreachable -> "The phone has no route to the Machine. Check that the phone is online and that Tailscale is on."
    ConnectFault.Timeout -> "The Machine did not answer in time. It may be off, asleep or offline."
    ConnectFault.LoginRefused ->
        "The Machine did not let $user log in. Check the user, and that the Machine's Tailscale SSH rules let it in."
}
