package com.dmsdev.gameclipper

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class AiResult(val segments: List<HighlightSegment>, val usedAi: Boolean, val message: String)

class UniversalAiService(context: Context) {

    private val prefs = context.getSharedPreferences("universal_ai", Context.MODE_PRIVATE)

    private fun read(key: String, old: String, fallback: String) =
        prefs.getString(key, null) ?: prefs.getString(old, null) ?: fallback

    private fun write(key: String, value: String) = prefs.edit().putString(key, value.trim()).apply()

    var baseUrl: String
        get() = read("base_url", "baseUrl", DEFAULT_BASE_URL)
        set(value) = write("base_url", value)
    var apiKey: String
        get() = read("api_key", "apiKey", "")
        set(value) = write("api_key", value)
    var modelId: String
        get() = read("model_id", "modelId", DEFAULT_MODEL)
        set(value) = write("model_id", value)
    var gameName: String
        get() = read("game_name", "gameName", "MLBB")
        set(value) = write("game_name", value)
    var watermarkText: String
        get() = read("watermark_text", "watermarkText", "@DMSdev")
        set(value) = write("watermark_text", value)
    var cobaltUrl: String
        get() = read("cobalt_url", "cobaltUrl", "https://api.cobalt.tools")
        set(value) = write("cobalt_url", value)

    private fun keys() = apiKey.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }

    fun isConfigured() = keys().isNotEmpty() ||
        listOf("://localhost", "://127.0.0.1", "://10.", "://192.168.").any { baseUrl.contains(it) }

    private suspend fun chat(system: String, user: String): String = withContext(Dispatchers.IO) {
        check(isConfigured()) { "API key kosong" }
        var error = "tidak diketahui"
        for (key in keys().ifEmpty { listOf("") }) {
            ensureActive()
            try {
                return@withContext request(key, system, user)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.javaClass.simpleName
            }
        }
        throw IllegalStateException(error)
    }

    private fun buildChatEndpoint(rawUrl: String): String {
        val url = rawUrl.trim().trimEnd('/')
        return when {
            url.endsWith("/chat/completions") -> url
            url.contains("openrouter.ai/api") && !url.contains("/v1") -> "https://openrouter.ai/api/v1/chat/completions"
            url.contains("api.groq.com") && !url.contains("/openai/v1") -> "https://api.groq.com/openai/v1/chat/completions"
            else -> "$url/chat/completions"
        }
    }

    private fun request(key: String, system: String, user: String): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", system))
            .put(JSONObject().put("role", "user").put("content", user))
        val body = JSONObject().put("model", modelId).put("messages", messages)
        val connection = URL(buildChatEndpoint(baseUrl)).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            if (key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $key")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            check(connection.responseCode in 200..299) {
                "HTTP ${connection.responseCode} " + connection.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(300)
            }
            val text = connection.inputStream.bufferedReader().use { it.readText() }
            val content = JSONObject(text).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content").trim()
            check(content.isNotEmpty() && content != "null") { "Jawaban kosong" }
            return content
        } finally {
            connection.disconnect()
        }
    }

    suspend fun listModels(url: String, key: String): List<String> = withContext(Dispatchers.IO) {
        val connection = URL(url.trim().trimEnd('/') + "/models").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            if (key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $key")
            check(connection.responseCode in 200..299) { "HTTP ${connection.responseCode}" }
            val data = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).getJSONArray("data")
            val openRouter = url.contains("openrouter.ai")
            (0 until data.length()).map { data.getJSONObject(it) }.filter { item ->
                if (!openRouter) return@filter true
                val price = item.optJSONObject("pricing")
                val output = item.optJSONObject("architecture")?.optJSONArray("output_modalities")
                price?.optString("prompt")?.toDoubleOrNull() == 0.0 &&
                    price.optString("completion").toDoubleOrNull() == 0.0 &&
                    (output == null || (output.length() == 1 && output.optString(0) == "text"))
            }.map { it.getString("id") }.sortedWith(compareBy({ it != "openrouter/free" }, { it }))
        } finally {
            connection.disconnect()
        }
    }

    suspend fun askPrompt(
        context: Context,
        userPrompt: String,
        systemHint: String = "Kamu adalah asisten kreator konten gaming & podcast Indonesia yang cerdas, singkat, dan to the point."
    ): Pair<Boolean, String> = try {
        true to chat(systemHint, userPrompt)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false to "AI gagal: ${e.message}"
    }

    suspend fun testConnection(context: Context): Pair<Boolean, String> {
        val (ok, text) = askPrompt(context, "Balas satu kata: OK")
        return ok to if (ok) "Terhubung ke $modelId" else text
    }

    suspend fun enhance(
        segments: List<HighlightSegment>,
        mode: ClipMode = ClipMode.GAME,
        customPrompt: String = ""
    ): AiResult {
        val tags = if (mode == ClipMode.MEME_EXE) {
            "#mlbbexe #memegaming #ngakak #fyp"
        } else if (mode == ClipMode.PODCAST) {
            "#podcast #podcastindonesia #diskusi #fyp"
        } else {
            "#${gameName.lowercase().filter { it.isLetterOrDigit() }} #gaming #fyp"
        }
        val local = segments.map { it.copy(caption = it.caption.ifBlank { "simak sampai habis $tags" }) }
        val task = if (mode == ClipMode.MEME_EXE) {
            "Editor video .exe $gameName. Judul meme receh/absurd Indonesia huruf kapital maks 7 kata, contoh gaya PANIK GAK TUH. Caption kocak + #mlbbexe #memegaming #ngakak #fyp."
        } else if (mode == ClipMode.PODCAST) {
            "Editor klip podcast. Buat judul hook storytelling/edukasi maks 9 kata dan caption + hashtag podcast/diskusi."
        } else {
            "Editor klip game $gameName. Prioritaskan momen aksi terbaik, judul hook viral maks 8 kata, caption + hashtag FYP game."
        }
        val system = "$task Kamu hanya menerima waktu dan skor audio, bukan video atau transkrip. " +
            "Jangan mengarang kejadian atau ucapan. Balas hanya JSON: " +
            "{\"clips\":[{\"index\":0,\"title\":\"\",\"reason\":\"\",\"score\":80,\"caption\":\"\"}]}"
        val list = JSONArray()
        local.forEachIndexed { i, s ->
            list.put(JSONObject().put("index", i).put("startSec", s.startMs / 1000).put("endSec", s.endMs / 1000).put("audioScore", s.score))
        }
        val extra = if (customPrompt.isBlank()) "" else "PRIORITASKAN instruksi user ini: $customPrompt\n"
        return try {
            val content = chat(system, "${extra}Klip: $list")
            val json = JSONObject(content.substring(content.indexOf('{'), content.lastIndexOf('}') + 1))
            val clips = json.getJSONArray("clips")
            val result = local.toMutableList()
            var applied = 0
            for (i in 0 until clips.length()) {
                val item = clips.getJSONObject(i)
                val index = item.optInt("index", -1)
                val old = result.getOrNull(index) ?: continue
                val limit = if (mode == ClipMode.MEME_EXE) 7 else if (mode == ClipMode.PODCAST) 9 else 8
                val title = item.optString("title").trim().split(Regex("\\s+")).take(limit).joinToString(" ")
                result[index] = old.copy(
                    title = title.ifBlank { old.title },
                    reason = item.optString("reason").ifBlank { old.reason },
                    score = item.optInt("score", old.score).coerceIn(1, 100),
                    caption = item.optString("caption").ifBlank { old.caption }
                )
                applied++
            }
            check(applied > 0) { "Respons AI kosong" }
            AiResult(result, true, "AI berhasil")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AiResult(local, false, "Mode lokal (${e.message})")
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        const val DEFAULT_MODEL = "openrouter/free"
    }
}
