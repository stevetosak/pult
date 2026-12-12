package net.tosak.pult.push

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings

/** A page of the phone's settings that a push can depend on, and the intent that opens it. */
class SettingsPage(val title: String, private val intent: (Context) -> Intent) {
    /** Opens the page; returns the failure, or null when Android started it. */
    fun open(context: Context): String? = try {
        context.startActivity(intent(context))
        null
    } catch (e: ActivityNotFoundException) {
        "not found"
    } catch (e: SecurityException) {
        "refused: ${e.message}"
    }
}

object SettingsPages {
    val all = listOf(
        SettingsPage("Notifications of the app") {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, it.packageName)
        },
        SettingsPage("Alarm channel") {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, it.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, PushChannels.ALARM)
        },
        SettingsPage("Do Not Disturb access, list") { Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) },
        SettingsPage("Do Not Disturb access, this app") {
            Intent("android.settings.NOTIFICATION_POLICY_ACCESS_DETAIL_SETTINGS", packageUri(it))
        },
        SettingsPage("Battery: ask to ignore optimizations") {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri(it))
        },
        SettingsPage("Battery: Android's list") { Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) },
        SettingsPage("Battery saver of the app (maker)") {
            Intent().setComponent(
                ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
            ).putExtra("package_name", it.packageName).putExtra("package_label", "Pult debug")
        },
        SettingsPage("Autostart (maker), component") {
            Intent().setComponent(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
        },
        SettingsPage("Autostart (maker), action") {
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT)
        },
        SettingsPage("Other permissions (maker)") {
            Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", it.packageName)
        },
        SettingsPage("App info") { Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri(it)) },
    )

    private fun packageUri(context: Context): Uri = Uri.fromParts("package", context.packageName, null)
}
