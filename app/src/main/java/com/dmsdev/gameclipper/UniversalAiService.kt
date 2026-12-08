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

    var baseUrl: String
        get() = prefs.getString("baseUrl", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        set(value) = prefs.edit().putString("baseUrl", value.trim()).apply()

    var apiKey: String
        get() = prefs.getString("apiKey", "") ?: ""
        set(value) = prefs.edit().putString("apiKey", value.trim()).apply()

    var modelId: String
        get() = prefs.getString("modelId", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(value) = prefs.edit().putString("modelId", value.trim()).apply()

    var gameName: String
        get() = prefs.getString("gameName", "Mobile Legends") ?: "Mobile Legends"
        set(value) = prefs.edit().putString("gameName", value.trim()).apply()

    var watermarkText: String
        get() = prefs.getString("watermarkText", "@DMSdev") ?: "@DMSdev"
        set(value) = prefs.edit().putString("watermarkText", value.trim()).apply()

    fun keys(): List<String> = apiKey.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun isLocal(): Boolean =
        listOf("://localhost", "://127.0.0.1", "://10.", "://192.168.").any { baseUrl.contains(it) }

    fun isConfigured(): Boolean = keys().isNotEmpty() || isLocal()

    private fun defaultCaption(): String {
        val tags = when (gameName) {
            "Mobile Legends" -> "#mobilelegends #mlbb #mlbbindonesia"
            "Free Fire" -> "#freefire #ff #freefireindonesia"
            "PUBG Mobile" -> "#pubgmobile #pubg #pubgmindonesia"
            "Honor of Kings" -> "#honorofkings #hok #hokindonesia"
            else -> "#game #gaming"
        }
        return "momennya dapet nih 🔥 $tags #fyp"
    }

    suspend fun enhance(segments: List<HighlightSegment>): AiResult = withContext(Dispatchers.IO) {
        val local = segments.map { it.copy(caption = it.caption.ifBlank { defaultCaption() }) }
        if (!isConfigured()) return@withContext AiResult(local, false, "API key kosong, pakai mode lokal")
        val candidates = keys().ifEmpty { listOf("") }
        var lastError = "tidak diketahui"
        for ((number, key) in candidates.withIndex()) {
            ensureActive()
            try {
                val merged = parse(request(key, local), local)
                return@withContext AiResult(merged, true, "AI berhasil (key ${number + 1}/${candidates.size})")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
            }
        }
        AiResult(local, false, "AI gagal ($lastError), pakai mode lokal")
    }

    private fun request(key: String, segments: List<HighlightSegment>): String {
        val list = JSONArray()
        segments.forEachIndexed { index, s ->
            list.put(
                JSONObject()
                    .put("index", index)
                    .put("startSec", s.startMs / 1000)
                    .put("endSec", s.endMs / 1000)
                    .put("audioScore", s.score)
            )
        }
        val system = "Kamu editor konten TikTok gaming Indonesia. Kamu hanya menerima data lonjakan audio, " +
            "tidak melihat video, jadi jangan mengarang jenis kill atau kejadian spesifik. " +
            "Balas hanya JSON valid tanpa markdown dengan format " +
            "{\"clips\":[{\"index\":0,\"title\":\"maks 8 kata\",\"reason\":\"singkat\",\"score\":80,\"caption\":\"caption santai + hashtag\"}]}"
        val user = "Game: $gameName. Buat judul hook, alasan, skor 1-100, dan caption berhashtag FYP untuk klip ini: $list"
        val body = JSONObject()
            .put("model", modelId)
            .put("temperature", 0.8)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", system))
                    .put(JSONObject().put("role", "user").put("content", user))
            )
        val connection = URL(baseUrl.trimEnd('/') + "/chat/completions").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("X-Title", "DMSdev Game Clipper")
            if (key.isNotEmpty()) connection.setRequestProperty("Authorization", "Bearer $key")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return JSONObject(text).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        } finally {
            connection.disconnect()
        }
    }

    private fun parse(content: String, segments: List<HighlightSegment>): List<HighlightSegment> {
        val from = content.indexOf('{')
        val to = content.lastIndexOf('}')
        require(from >= 0 && to > from) { "Respons AI bukan JSON" }
        val clips = JSONObject(content.substring(from, to + 1)).getJSONArray("clips")
        val result = segments.toMutableList()
        var applied = 0
        for (i in 0 until clips.length()) {
            val item = clips.optJSONObject(i) ?: continue
            val index = item.optInt("index", -1)
            if (index !in result.indices) continue
            val old = result[index]
            val title = item.optString("title").trim().split(Regex("\\s+")).take(8).joinToString(" ")
            result[index] = old.copy(
                title = title.ifBlank { old.title },
                reason = item.optString("reason").ifBlank { old.reason },
                score = item.optInt("score", old.score).coerceIn(1, 100),
                caption = item.optString("caption").ifBlank { old.caption }
            )
            applied++
        }
        require(applied > 0) { "Respons AI kosong" }
        return result
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://openrouter.ai/api/v1"
        const val DEFAULT_MODEL = "google/gemini-2.5-flash"
    }
}
