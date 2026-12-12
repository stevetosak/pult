package net.tosak.pult.push

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import org.json.JSONObject

/** How this process started and how the one before it ended: the app's own proof that it was closed. */
object ProcessHistory {
    fun read(context: Context): JSONObject {
        val manager = context.getSystemService(ActivityManager::class.java)
        val history = JSONObject()
            .put("pid", Process.myPid())
            .put("processStart", System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()))
        manager.getHistoricalProcessExitReasons(null, 0, 1).firstOrNull()?.let {
            history.put(
                "lastExit",
                JSONObject().put("at", it.timestamp).put("pid", it.pid).put("reason", it.reason)
                    .put("description", it.description ?: ""),
            )
        }
        if (Build.VERSION.SDK_INT >= 35) {
            manager.getHistoricalProcessStartReasons(1).firstOrNull()?.let {
                history.put(
                    "start",
                    JSONObject().put("pid", it.pid).put("reason", it.reason).put("type", it.startType)
                        .put("wasForceStopped", it.wasForceStopped()),
                )
            }
        }
        return history
    }
}
