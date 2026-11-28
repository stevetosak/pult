package net.tosak.pult

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import net.tosak.pult.base.MonoStyle
import net.tosak.pult.base.Panel
import net.tosak.pult.base.PultTheme

/** The one Activity: the lock, then the Panels, with the banner card over them. */
class MainActivity : FragmentActivity() {
    private val container get() = (application as PultApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PultTheme {
                val locked by container.lock.locked.collectAsStateWithLifecycle()
                val banner by container.banner.collectAsStateWithLifecycle()
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (locked) {
                        LockScreen(onUnlock = ::authenticate)
                    } else {
                        Box(Modifier.fillMaxSize()) {
                            PanelHost(container.panels)
                            banner?.let { BannerCard(it, onOpen = ::open, onClose = container::dismissBanner) }
                        }
                    }
                }
            }
        }
    }

    /** Asks for a strong biometric, or the phone's PIN as a fallback (ADR 0007). */
    private fun authenticate() {
        val allowed = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) return
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    container.lock.unlock()
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Pult")
                .setAllowedAuthenticators(allowed)
                .build(),
        )
    }

    /** Opens a check link in the browser, only on the Operator's tap. */
    private fun open(banner: Banner) {
        val link = banner.link ?: return
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.toString())))
    }
}

@Composable
private fun LockScreen(onUnlock: () -> Unit) {
    LaunchedEffect(Unit) { onUnlock() }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Pult is locked", style = MaterialTheme.typography.headlineSmall)
        Text(
            "It needs a fingerprint or the phone's PIN.",
            Modifier.padding(top = 8.dp, bottom = 24.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onUnlock) { Text("Unlock") }
    }
}

/** The Panels; the navigation bar shows only when there is more than one (ADR 0006). */
@Composable
private fun PanelHost(panels: List<Panel>) {
    val nav = rememberNavController()
    Scaffold(
        bottomBar = {
            if (panels.size > 1) {
                val entry by nav.currentBackStackEntryAsState()
                NavigationBar {
                    panels.forEach { panel ->
                        NavigationBarItem(
                            selected = entry?.destination?.parent?.route == panel.id,
                            onClick = {
                                nav.navigate(panel.id) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            icon = { Icon(panel.icon, contentDescription = null) },
                            label = { Text(panel.title) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = panels.first().id, modifier = Modifier.padding(padding).consumeWindowInsets(padding)) {
            panels.forEach { panel -> with(panel) { graph(nav) } }
        }
    }
}

/** A login waits for a check: the link's host in plain text, opened only on a tap. */
@Composable
private fun BannerCard(banner: Banner, onOpen: (Banner) -> Unit, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.TopCenter) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(banner.text, style = MonoStyle.merge(MaterialTheme.typography.bodySmall))
                banner.host?.let { Text("Link to $it", style = MaterialTheme.typography.labelLarge) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClose) { Text("Close") }
                    if (banner.link != null) Button(onClick = { onOpen(banner) }) { Text("Open") }
                }
            }
        }
    }
}
