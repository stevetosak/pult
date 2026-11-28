package net.tosak.pult.base

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

/**
 * Blocks screenshots and the screen's preview in the recent apps while it is
 * in the composition (FLAG_SECURE). The terminal and the Secret field screens
 * use it (ADR 0007). A debug build leaves screenshots on, so the terminal
 * screens can be seen while the app is debugged (ADR 0007, amendment).
 */
@Composable
fun SecureScreen() {
    val activity = LocalContext.current as? Activity ?: return
    if (activity.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return
    val window = activity.window
    DisposableEffect(window) {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
