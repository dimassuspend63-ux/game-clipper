package com.dmsdev.gameclipper

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

class VideoDownloaderService(private val context: Context) {

    private data class Source(val url: String, val title: String, val agent: String = BROWSER)

    suspend fun download(link: String, onProgress: (Long, Long, Int) -> Unit): Pair<Uri, String> =
        withContext(Dispatchers.IO) {
            val clean = Regex("https?://\\S+").find(link)?.value ?: error("Link tidak valid")
            val host = Uri.parse(clean).host.orEmpty().lowercase()
            fun isHost(domain: String) = host == domain || host.endsWith(".$domain")
            val tiktok = isHost("tiktok.com")
            val youtube = isHost("youtube.com") || isHost("youtu.be")
            require(tiktok || youtube) { "Hanya link YouTube atau TikTok" }

            val resolvers = mutableListOf<Pair<String, () -> Source>>()
            if (tiktok) resolvers.add("TikWM" to { tikwm(clean) })
            resolvers.add("Cobalt" to { cobalt(clean) })
            if (youtube) resolvers.add("InnerTube" to { innerTube(clean) })

            val errors = mutableListOf<String>()
            context.cacheDir.listFiles { f -> f.name.startsWith("src_") }?.forEach { it.delete() }
            for ((name, resolve) in resolvers) {
                ensureActive()
                val file = File(context.cacheDir, "src_${System.currentTimeMillis()}.mp4")
                try {
                    val source = resolve()
                    val connection = open(source.url, source.agent)
                    try {
                        check(connection.responseCode in 200..299) { "HTTP ${connection.responseCode}" }
                        check(connection.contentType?.startsWith("text/") != true) { "Bukan file video" }
                        val total = connection.contentLengthLong
                        var done = 0L
                        var last = 0L
                        connection.inputStream.use { input ->
                            file.outputStream().use { output ->
                                val buffer = ByteArray(65536)
                                while (true) {
                                    ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    done += read
                                    if (done - last >= 262144) {
                                        last = done
                                        val percent = if (total > 0) (done * 100 / total).toInt() else 0
                                        onProgress(done, total, percent)
                                    }
                                }
                            }
                        }
                        check(done > 0 && (total <= 0 || done == total)) { "Unduhan tidak lengkap" }
                        onProgress(done, total, 100)
                        return@withContext Uri.fromFile(file) to source.title
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: CancellationException) {
                    file.delete()
                    throw e
                } catch (e: Exception) {
                    file.delete()
                    errors.add("$name: ${e.message}")
                }
            }
            error(errors.joinToString(" | "))
        }

    private fun open(url: String, agent: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 20_000
        readTimeout = 60_000
        setRequestProperty("User-Agent", agent)
    }

    private fun json(url: String, body: JSONObject? = null, agent: String = BROWSER): JSONObject {
        val connection = open(url, agent)
        try {
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            check(connection.responseCode in 200..299) { "HTTP ${connection.responseCode}" }
            return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }

    private fun tikwm(link: String): Source {
        val data = json("https://www.tikwm.com/api/?url=" + URLEncoder.encode(link, "UTF-8"))
            .getJSONObject("data")
        val path = data.optString("hdplay").ifBlank { data.optString("play") }
        check(path.isNotBlank()) { "URL video kosong" }
        val url = if (path.startsWith("/")) "https://www.tikwm.com$path" else path
        return Source(url, data.optString("title").ifBlank { "Video TikTok" })
    }

    private fun cobalt(link: String): Source {
        val prefs = context.getSharedPreferences("universal_ai", Context.MODE_PRIVATE)
        val base = prefs.getString("cobalt_url", null)?.ifBlank { null } ?: "https://api.cobalt.tools"
        val body = JSONObject().put("url", link).put("videoQuality", "720").put("filenameStyle", "basic")
        val response = json(base, body)
        val url = response.optString("url")
        check(url.isNotBlank()) { "Status ${response.optString("status")}" }
        return Source(url, response.optString("filename").ifBlank { "Video unduhan" })
    }

    private fun innerTube(link: String): Source {
        val id = Regex("(?:v=|youtu\\.be/|/shorts/)([A-Za-z0-9_-]{11})").find(link)?.groupValues?.get(1)
            ?: error("Video ID tidak ditemukan")
        val client = JSONObject()
            .put("clientName", "ANDROID")
            .put("clientVersion", "20.10.38")
            .put("androidSdkVersion", 30)
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("videoId", id)
        val response = json("https://www.youtube.com/youtubei/v1/player", body, YOUTUBE)
        val formats = response.optJSONObject("streamingData")?.optJSONArray("formats")
            ?: error("Stream tidak tersedia")
        val usable = (0 until formats.length()).map { formats.getJSONObject(it) }
            .filter { it.has("url") && it.optString("mimeType").startsWith("video/mp4") }
        val best = usable.firstOrNull { it.optInt("itag") == 22 }
            ?: usable.firstOrNull { it.optInt("itag") == 18 }
            ?: usable.maxByOrNull { it.optInt("height") }
            ?: error("MP4 muxed tidak tersedia")
        val title = response.optJSONObject("videoDetails")?.optString("title").orEmpty()
        return Source(best.getString("url"), title.ifBlank { "Video YouTube" }, YOUTUBE)
    }

    private companion object {
        const val BROWSER = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
        const val YOUTUBE = "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip"
    }
}
