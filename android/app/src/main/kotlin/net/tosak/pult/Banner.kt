package net.tosak.pult

import java.net.URI

/**
 * A banner a Machine sent during a login (ADR 0007). A check banner carries an
 * https link, which the app shows with its host and opens only on a tap.
 */
data class Banner(val machineId: String, val text: String, val link: URI?) {
    /** The host of the link, shown in plain text beside the Open button. */
    val host: String? get() = link?.host

    companion object {
        private val https = Regex("""https://[^\s"'<>]+""")

        fun parse(machineId: String, text: String): Banner {
            val link = https.find(text)?.value?.let { runCatching { URI(it) }.getOrNull() }
                ?.takeIf { it.scheme == "https" && !it.host.isNullOrEmpty() }
            return Banner(machineId, text.trim(), link)
        }
    }
}
