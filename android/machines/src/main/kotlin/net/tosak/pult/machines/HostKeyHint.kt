package net.tosak.pult.machines

/**
 * The command that prints the host key fingerprints on the Machine itself,
 * for the Operator to compare with the one Pult shows. `pult host-key` reads
 * the keys of OpenSSH and of Tailscale SSH, whose key files ssh-keygen 8.9
 * cannot read, and names the sudo command when a key needs root.
 */
const val FINGERPRINT_COMMAND = "pult host-key"
