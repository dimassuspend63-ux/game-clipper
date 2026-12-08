package com.dmsdev.gameclipper

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class AiAnalysisResult(
    val segments: List<HighlightSegment>,
    val statusNote: String
)

object UniversalAiService {

    private const val PREFS_NAME = "game_clipper_ai_prefs"

    fun saveConfig(context: Context, baseUrl: String, apiKey: String, modelId: String, gameName: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString("base_url", baseUrl.trim())
            .putString("api_key", apiKey.trim())
            .putString("model_id", modelId.trim())
            .putString("game_name", gameName.trim())
            .apply()
    }

    fun getBaseUrl(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("base_url", "https://openrouter.ai/api/v1") ?: "https://openrouter.ai/api/v1"

    fun getApiKey(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("api_key", "") ?: ""

    fun getModelId(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("model_id", "google/gemini-2.5-flash") ?: "google/gemini-2.5-flash"

    fun getGameName(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("game_name", "Mobile Legends") ?: "Mobile Legends"

    fun refineWithAi(context: Context, candidates: List<HighlightSegment>): AiAnalysisResult {
        if (candidates.isEmpty()) {
            return AiAnalysisResult(emptyList(), "Tidak ada segmen ditemukan.")
        }

        val rawUrl = getBaseUrl(context)
        val apiKey = getApiKey(context)
        val modelId = getModelId(context)
        val gameName = getGameName(context)

        val isLocal = rawUrl.contains("127.0.0.1") || rawUrl.contains("localhost")
        if (apiKey.isBlank() && !isLocal) {
            return AiAnalysisResult(
                candidates,
                "Mode Lokal (API Key kosong — memakai skor audio gameplay)"
            )
        }

        return try {
            val cleanBase = rawUrl.trimEnd('/')
            val endpoint = if (cleanBase.endsWith("/chat/completions")) cleanBase else "$cleanBase/chat/completions"

            val candidateDesc = buildString {
                candidates.forEachIndexed { idx, seg ->
                    append("[$idx] ${formatTime(seg.startMs)} - ${formatTime(seg.endMs)} (skor audio: ${seg.score}/100)\n")
                }
            }

            val prompt = """
                Kamu adalah editor klip gaming viral TikTok/Shorts untuk game $gameName.
                Berikut kandidat timestamp momen dengan intensitas audio tinggi:
                $candidateDesc
                Tugasmu:
                1. Pilih & urutkan segmen terbaik (boleh semua) untuk dijadikan klip pendek.
                2. Buat judul hook singkat bahasa Indonesia yang memancing penonton (maksimal 8 kata) dan alasan singkatnya.
                Balas HANYA JSON valid tanpa markdown dengan format:
                {"clips":[{"index":0,"title":"Judul Hook Viral","reason":"Alasan singkat","score":95}]}
            """.trimIndent()

            val msgObj = JSONObject().apply {
                put("role", "user")
                put("content", prompt)
            }
            val bodyJson = JSONObject().apply {
                put("model", modelId)
                put("messages", JSONArray().put(msgObj))
                put("temperature", 0.7)
            }

            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 30_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(bodyJson.toString()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }

            if (code !in 200..299) {
                return AiAnalysisResult(candidates, "Fallback Lokal (HTTP $code dari API)")
            }

            val root = JSONObject(responseText)
            var content = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()

            if (content.startsWith("```")) {
                content = content.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            }

            val parsed = JSONObject(content)
            val clipsArr = parsed.getJSONArray("clips")
            val refined = mutableListOf<HighlightSegment>()

            for (i in 0 until clipsArr.length()) {
                val item = clipsArr.getJSONObject(i)
                val idx = item.optInt("index", -1)
                if (idx in candidates.indices) {
                    val base = candidates[idx]
                    refined.add(
                        base.copy(
                            title = item.optString("title", base.title),
                            reason = item.optString("reason", base.reason),
                            score = item.optInt("score", base.score).coerceIn(1, 100)
                        )
                    )
                }
            }

            if (refined.isEmpty()) {
                AiAnalysisResult(candidates, "Fallback Lokal (Format JSON AI tidak sesuai)")
            } else {
                AiAnalysisResult(refined, "Berhasil dianalisis oleh AI ($modelId)")
            }
        } catch (e: Exception) {
            AiAnalysisResult(candidates, "Fallback Lokal (${e.javaClass.simpleName})")
        }
    }

    fun formatTime(ms: Long): String {
        val totalSec = ms / 1000L
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format("%02d:%02d", m, s)
    }
}
