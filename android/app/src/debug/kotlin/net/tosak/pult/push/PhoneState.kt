package net.tosak.pult.push

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import org.json.JSONObject

/** What the app can read of the settings a push depends on, and of the phone's sleep. */
object PhoneState {
    /** MIUI's and HyperOS's own operation for Autostart; Android has no such number. */
    private const val OP_AUTO_START = 10008

    fun settings(context: Context): JSONObject {
        val notifications = context.getSystemService(NotificationManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        val activity = context.getSystemService(ActivityManager::class.java)
        val channels = JSONObject()
        notifications.notificationChannels.forEach {
            channels.put(
                it.id,
                JSONObject().put("importance", it.importance).put("bypassDnd", it.canBypassDnd())
                    .put("sound", it.sound != null),
            )
        }
        return JSONObject()
            .put("notifications", notifications.areNotificationsEnabled())
            .put("channels", channels)
            .put("dndAccess", notifications.isNotificationPolicyAccessGranted)
            .put("dndFilter", notifications.currentInterruptionFilter)
            .put("ignoresBatteryOptimizations", power.isIgnoringBatteryOptimizations(context.packageName))
            .put("backgroundRestricted", activity.isBackgroundRestricted)
            .put("standbyBucket", context.getSystemService(UsageStatsManager::class.java).appStandbyBucket)
            .put("powerSave", power.isPowerSaveMode)
            .put("autostart", autostart(context))
    }

    fun sleep(context: Context): JSONObject {
        val power = context.getSystemService(PowerManager::class.java)
        return JSONObject()
            .put("interactive", power.isInteractive)
            .put("deepIdle", power.isDeviceIdleMode)
            .put("lightIdle", Build.VERSION.SDK_INT >= 33 && power.isDeviceLightIdleMode)
    }

    /**
     * Autostart has no public API. Two ways by reflection, each reported with
     * its answer or its failure: Android's hidden check with the maker's
     * operation number, and the maker's own helper class.
     */
    private fun autostart(context: Context): JSONObject = JSONObject()
        .put("appOps", attempt {
            val check = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
            )
            check.invoke(
                context.getSystemService(AppOpsManager::class.java), OP_AUTO_START, Process.myUid(), context.packageName,
            )
        })
        .put("makerHelper", attempt {
            Class.forName("android.miui.AppOpsUtils")
                .getMethod("getApplicationAutoStart", Context::class.java, String::class.java)
                .invoke(null, context, context.packageName)
        })

    private fun attempt(read: () -> Any?): Any = try {
        read() ?: "null"
    } catch (e: ReflectiveOperationException) {
        "${e.javaClass.simpleName}: ${(e.cause ?: e).message}"
    }
}
