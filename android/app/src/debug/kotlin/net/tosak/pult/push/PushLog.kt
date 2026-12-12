package net.tosak.pult.push

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File

/**
 * The spike's log on the phone: one JSON object on each line of
 * files/push-log.jsonl. The laptop reads it with adb's run-as, also long
 * after the push, so a test needs no adb connection while it runs.
 */
object PushLog {
    private const val FILE = "push-log.jsonl"

    @Synchronized
    fun append(context: Context, event: String, fields: JSONObject) {
        val line = JSONObject().put("event", event).put("at", System.currentTimeMillis())
        fields.keys().forEach { line.put(it, fields.get(it)) }
        File(context.filesDir, FILE).appendText(line.toString() + "\n")
        Log.i("PushSpike", "$event ${fields.optString("id")}")
    }
}
