package net.tosak.pult.push

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.tosak.pult.base.PultTheme
import org.json.JSONObject
import java.io.File

/**
 * The spike's one screen: each setting as the app reads it, and a button for
 * each settings page. Each time it comes to the front it logs the settings,
 * so a change made on a page shows in the log.
 */
class PushSpikeActivity : ComponentActivity() {
    private var settings by mutableStateOf("")
    private var result by mutableStateOf("")

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PushChannels.create(this)
        setContent {
            PultTheme {
                Surface {
                    LazyColumn(Modifier.safeDrawingPadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { Text(settings) }
                        item { Text(result) }
                        item {
                            Button(onClick = ::askForNotifications) { Text("Ask for the notification permission") }
                        }
                        items(SettingsPages.all) { page ->
                            OutlinedButton(onClick = { openPage(page) }) { Text(page.title) }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        PushChannels.create(this)
        val read = PhoneState.settings(this).put("registered", File(filesDir, PushService.ID_FILE).exists())
        settings = read.toString(2)
        PushLog.append(this, "settings", read)
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun openPage(page: SettingsPage) {
        result = "${page.title}: ${page.open(this) ?: "opened"}"
        PushLog.append(this, "page", JSONObject().put("page", page.title).put("result", result))
    }
}
