package net.tosak.pult

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.tosak.pult.base.Panel
import net.tosak.pult.bridge.PultCore
import net.tosak.pult.machines.MachinesPanel

/**
 * What the app's parts share, made once per process (ADR 0006: own-code
 * wiring). The lists of Panels and Features are here, in one place.
 */
class AppContainer(context: Context) {
    private val _banner = MutableStateFlow<Banner?>(null)

    /** The banner to show over every screen; null when none. */
    val banner: StateFlow<Banner?> = _banner.asStateFlow()

    val lock = AppLock()

    val core: PultCore = PultCore.open(context.filesDir) { machineId, text ->
        _banner.value = Banner.parse(machineId, text)
    }

    val panels: List<Panel> = listOf(
        MachinesPanel(core, features = emptyList()),
    )

    fun dismissBanner() {
        _banner.value = null
    }
}
