package net.tosak.pult.push

import android.os.SystemClock
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Stands for the receipt to the hub: one short HTTPS request to a public
 * connectivity check that answers 204. It sends nothing of the app or the
 * phone: a fixed user agent takes the place of the default one, which names
 * the phone's model.
 */
object Receipt {
    private const val URL_204 = "https://cp.cloudflare.com/generate_204"
    private const val TIMEOUT_MS = 8000

    fun send(): JSONObject {
        val start = SystemClock.elapsedRealtime()
        val result = JSONObject()
        try {
            val connection = URL(URL_204).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", "connectivity-check")
            result.put("status", connection.responseCode)
            connection.disconnect()
        } catch (e: IOException) {
            result.put("error", "${e.javaClass.simpleName}: ${e.message}")
        }
        return result.put("tookMs", SystemClock.elapsedRealtime() - start)
    }
}
