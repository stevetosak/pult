package net.tosak.pult.machines

/**
 * The command that prints the host key fingerprints on the Machine itself,
 * for the Operator to compare with the one Pult shows, in the same groups.
 * `pult host-key` reads the keys of OpenSSH and of Tailscale SSH, whose key
 * files ssh-keygen 8.9 cannot read. The Tailscale SSH keys are readable only
 * by root, so the hint runs it with sudo; the shell finds pult first, because
 * sudo's secure_path leaves out ~/.local/bin, where pult installs. The one
 * command works on every Machine.
 */
const val FINGERPRINT_COMMAND = "sudo \"\$(command -v pult)\" host-key"
