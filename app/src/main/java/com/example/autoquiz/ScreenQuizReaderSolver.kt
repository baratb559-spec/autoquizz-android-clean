package com.example.autoquiz

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class ScreenQuizReaderSolver(
    private val apiKey: String
) {
    fun solveFromBitmap(bitmap: Bitmap): String? {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) return null

        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 75, baos)
        val base64Image = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

        val endpoint =
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent?key=$cleanKey"

        val payload = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply {
                            put(
                                "text",
                                "Baca soal pilihan ganda pada gambar ini dan balas hanya dengan satu huruf pilihan jawaban yang benar saja: A, B, C, atau D."
                            )
                        })
                        put(JSONObject().apply {
                            put("inline_data", JSONObject().apply {
                                put("mime_type", "image/jpeg")
                                put("data", base64Image)
                            })
                        })
                    })
                })
            })
        }

        val url = URL(endpoint)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            connectTimeout = 15000
            readTimeout = 20000
            doOutput = true
        }

        return try {
            conn.outputStream.use { os ->
                os.write(payload.toString().toByteArray(Charsets.UTF_8))
            }

            if (conn.responseCode !in 200..299) {
                val rawErr = (conn.errorStream ?: conn.inputStream)
                    ?.bufferedReader()
                    ?.use { it.readText() }
                    .orEmpty()
                val reason = extractErrorMessage(rawErr)
                throw IllegalStateException("HTTP ${conn.responseCode}: $reason")
            }

            val responseText = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(responseText)
            val candidates = json.optJSONArray("candidates") ?: return null
            val first = candidates.optJSONObject(0) ?: return null
            val content = first.optJSONObject("content") ?: return null
            val parts = content.optJSONArray("parts") ?: return null
            val rawText = parts.optJSONObject(0)?.optString("text")?.trim()?.uppercase() ?: return null

            val regexMatch = Regex("""\b([ABCD])\b""").find(rawText)?.groupValues?.getOrNull(1)
            if (regexMatch != null) return regexMatch

            listOf("A", "B", "C", "D").firstOrNull { rawText.startsWith(it) || rawText.contains(it) }
        } finally {
            conn.disconnect()
        }
    }

    private fun extractErrorMessage(rawError: String): String {
        if (rawError.isBlank()) return "No error body"
        return try {
            val errObj = JSONObject(rawError).optJSONObject("error")
            val status = errObj?.optString("status").orEmpty()
            val message = errObj?.optString("message").orEmpty()
            val combined = listOf(status, message).filter { it.isNotBlank() }.joinToString(" - ")
            if (combined.isNotBlank()) combined.take(90) else rawError.trim().take(90)
        } catch (_: Exception) {
            rawError.trim().replace("\n", " ").take(90)
        }
    }
}
