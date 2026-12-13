package net.tosak.pult.push

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.Context
import android.media.AudioAttributes
import android.os.SystemClock
import androidx.core.net.toUri
import org.json.JSONObject

/**
 * The channels under test. All are loud; they differ in what Do Not Disturb
 * sees: an alarm's sound, a notification's sound, or a notification's sound on
 * a channel that asks to bypass it. Each plays the app's own sound: the
 * phone's default notification sound can be "None", and then a channel that
 * uses it is silent while Android still reports a sound. Android keeps a
 * channel's sound for good, so a new sound needs new channel ids.
 */
object PushChannels {
    const val ALARM = "own_alarm"
    const val NORMAL = "own_normal"
    const val BYPASS = "own_bypass"

    private const val KEEP_MS = 10 * 60 * 1000L
    private const val SHOWN_WITHIN_MS = 1500L

    private val OLD = listOf("push_alarm", "push_normal", "push_bypass")

    /** Makes the channels. [BYPASS] only with Do Not Disturb access: Android drops the flag without it, for good. */
    fun create(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        OLD.forEach(manager::deleteNotificationChannel)
        manager.createNotificationChannel(channel(context, ALARM, "Alarm", AudioAttributes.USAGE_ALARM))
        manager.createNotificationChannel(channel(context, NORMAL, "Normal", AudioAttributes.USAGE_NOTIFICATION))
        if (manager.isNotificationPolicyAccessGranted) {
            manager.createNotificationChannel(
                channel(context, BYPASS, "Bypass", AudioAttributes.USAGE_NOTIFICATION).apply { setBypassDnd(true) },
            )
        }
    }

    private fun channel(context: Context, id: String, name: String, usage: Int) =
        NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            val attributes = AudioAttributes.Builder().setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            setSound("${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/raw/push_alarm".toUri(), attributes)
            enableVibration(true)
        }

    /** Posts the push's notification and reports if Android shows it: it is among the active ones. */
    fun show(context: Context, id: String, channelId: String): JSONObject {
        val manager = context.getSystemService(NotificationManager::class.java)
        create(context)
        val notification = Notification.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Push $id")
            .setContentText("A test of the spike")
            .setTimeoutAfter(KEEP_MS)
            // Android 16 plays an alarm channel as a notification unless the notification is an alarm too.
            .setCategory(if (channelId == ALARM) Notification.CATEGORY_ALARM else Notification.CATEGORY_STATUS)
            .build()
        val start = SystemClock.elapsedRealtime()
        manager.notify(id, 1, notification)
        var active = manager.activeNotifications.firstOrNull { it.tag == id }
        while (active == null && SystemClock.elapsedRealtime() - start < SHOWN_WITHIN_MS) {
            Thread.sleep(20)
            active = manager.activeNotifications.firstOrNull { it.tag == id }
        }
        return JSONObject()
            .put("shown", active != null)
            .put("shownAt", active?.postTime ?: JSONObject.NULL)
            .put("channel", channelId)
    }
}
