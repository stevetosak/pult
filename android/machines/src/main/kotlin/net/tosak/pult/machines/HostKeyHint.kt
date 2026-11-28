package net.tosak.pult.machines

/**
 * The commands that print a host key's fingerprint on the Machine itself, for
 * the Operator to compare with the one Pult shows: one for OpenSSH, which
 * keeps its keys in /etc/ssh, and one for Tailscale SSH, which keeps its own
 * keys where only root reads them.
 */
fun fingerprintCommands(algorithm: String): List<String> {
    val type = when {
        algorithm == "ssh-ed25519" -> "ed25519"
        algorithm.startsWith("ecdsa-") -> "ecdsa"
        algorithm == "ssh-rsa" || algorithm.startsWith("rsa-") -> "rsa"
        else -> return listOf("ssh-keygen -lf <the host key file>")
    }
    return listOf(
        "ssh-keygen -lf /etc/ssh/ssh_host_${type}_key.pub",
        "sudo ssh-keygen -lf /var/lib/tailscale/ssh/ssh_host_${type}_key",
    )
}
