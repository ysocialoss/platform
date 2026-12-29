package cc.ysocial.android.update

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal class ChecksumMismatch : IOException()

internal class UpdateDownload(private val update: AvailableUpdate, private val target: File) {
    private val partial = File(target.path + PARTIAL_SUFFIX)

    suspend fun run(network: Network?, onProgress: (Float?) -> Unit) = withContext(Dispatchers.IO) {
        partial.parentFile?.mkdirs()
        val url = URL(update.url)
        val connection = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            val before = partial.length()
            if (before > 0) connection.setRequestProperty("Range", "bytes=$before-")
            val code = connection.responseCode
            if (code == HTTP_RANGE_NOT_SATISFIABLE) partial.delete()
            if (code !in 200..299) throw IOException("HTTP $code")
            val resumed = code == HttpURLConnection.HTTP_PARTIAL
            var done = if (resumed) before else 0L
            val total = connection.contentLengthLong.takeIf { it > 0 }?.plus(done) ?: update.size
            var shown = -1
            connection.inputStream.use { input ->
                FileOutputStream(partial, resumed).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        val percent = total?.let { (done * 100 / it).toInt() } ?: continue
                        if (percent != shown) {
                            shown = percent
                            ensureActive()
                            onProgress(done.toFloat() / total)
                        }
                    }
                }
            }
            if (total != null && done != total) throw IOException("Got $done of $total bytes")
            if (update.sha256 != null && sha256(partial) != update.sha256) {
                partial.delete()
                throw ChecksumMismatch()
            }
            if (!partial.renameTo(target)) throw IOException("Can't move the download into place")
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PARTIAL_SUFFIX = ".part"
        private const val HTTP_RANGE_NOT_SATISFIABLE = 416
    }
}
