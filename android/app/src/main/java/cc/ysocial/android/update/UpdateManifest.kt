package cc.ysocial.android.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class AvailableUpdate(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val sha256: String?,
    val size: Long?,
    val notes: String?,
    val minVersionCode: Int?,
) {
    fun requiredFor(installed: Int) = (minVersionCode ?: 0) > installed

    companion object {
        fun parse(text: String): AvailableUpdate {
            val json = JSONObject(text)
            val code = json.getInt("versionCode")
            return AvailableUpdate(
                versionCode = code,
                versionName = json.optString("versionName").ifBlank { code.toString() },
                url = json.getString("url"),
                sha256 = json.optString("sha256").trim().lowercase().takeIf { it.length == 64 },
                size = json.optLong("size", -1).takeIf { it > 0 },
                notes = json.optString("notes").takeIf { it.isNotBlank() },
                minVersionCode = json.optInt("minVersionCode", 0).takeIf { it > 0 },
            )
        }
    }
}

class UpdateManifest(private val url: String) {
    suspend fun newerThan(installed: Int): AvailableUpdate? = withContext(Dispatchers.IO) {
        runCatching {
            val bust = System.currentTimeMillis() / 60_000
            val separator = if ('?' in url) '&' else '?'
            val connection = URL("$url${separator}t=$bust").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.useCaches = false
                connection.setRequestProperty("Cache-Control", "no-cache")
                if (connection.responseCode !in 200..299) return@runCatching null
                AvailableUpdate.parse(connection.inputStream.bufferedReader().use { it.readText() })
                    .takeIf { it.versionCode > installed && it.url.isNotBlank() }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }
}
