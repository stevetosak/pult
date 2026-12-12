package net.tosak.pult.push

import android.os.Handler
import android.os.Looper
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject
import java.io.File
import kotlin.system.exitProcess

/**
 * Receives a push, shows it, sends the receipt, and logs each step. The first
 * line is written before anything else, so a process that Android ends early
 * still leaves the proof that the push came.
 */
class PushService : FirebaseMessagingService() {
    /** The installation id is the address of a push. It goes into its own file, never into the log. */
    override fun onRegistered(installationId: String) {
        File(filesDir, ID_FILE).writeText(installationId)
        PushLog.append(this, "registered", JSONObject())
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val receivedAt = System.currentTimeMillis()
        val id = message.data["id"] ?: "none"
        PushLog.append(
            this, "received",
            ProcessHistory.read(this)
                .put("id", id)
                .put("sentAt", message.data["sentAt"]?.toLongOrNull() ?: JSONObject.NULL)
                .put("fcmSentAt", message.sentTime)
                .put("receivedAt", receivedAt)
                .put("priority", message.priority)
                .put("originalPriority", message.originalPriority)
                .put("sleep", PhoneState.sleep(this)),
        )
        val shown = PushChannels.show(this, id, message.data["channel"] ?: PushChannels.ALARM)
        val receipt = Receipt.send()
        PushLog.append(
            this, "handled",
            shown.put("id", id).put("receipt", receipt).put("settings", PhoneState.settings(this)),
        )
        if (message.data["exit"] == "1") endProcessSoon()
    }

    override fun onDeletedMessages() = PushLog.append(this, "deleted", JSONObject())

    /**
     * For the test with the phone asleep and no adb: the app ends its own
     * process, so the next push finds it closed. It waits until Play services
     * has the answer for this push, or it would send the push again.
     */
    private fun endProcessSoon() {
        Handler(Looper.getMainLooper()).postDelayed({ exitProcess(0) }, EXIT_AFTER_MS)
    }

    companion object {
        const val ID_FILE = "push-id"
        private const val EXIT_AFTER_MS = 5000L
    }
}
