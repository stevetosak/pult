package net.tosak.pult

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The fingerprint lock's state (ADR 0007): locked at every cold start, and
 * again when the app comes back after more than [grace] milliseconds in the
 * background, so the browser round trip of a check needs no new scan.
 */
class AppLock(
    private val grace: Long = GRACE_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var backgroundSince: Long? = null

    fun unlock() {
        _locked.value = false
    }

    fun onBackground() {
        backgroundSince = now()
    }

    fun onForeground() {
        val since = backgroundSince ?: return
        backgroundSince = null
        if (now() - since > grace) _locked.value = true
    }

    companion object {
        const val GRACE_MS = 60_000L
    }
}
