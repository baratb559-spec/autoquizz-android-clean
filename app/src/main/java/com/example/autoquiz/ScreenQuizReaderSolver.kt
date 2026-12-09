package com.example.autoquiz

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class QuizDetectionResult(
    val answer: String? = null,
    val optionCoords: Map<String, Pair<Float, Float>> = emptyMap(),
    val statusDetail: String? = null
)

class ScreenQuizReaderSolver(
    private val apiKey: String = ""
) {

    private val candidateModels = listOf(
        "gemini-flash-latest",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite"
    )

    fun solve(bitmap: Bitmap, onStatus: ((String) -> Unit)? = null): String? {
        return solveFromBitmap(bitmap = bitmap, apiKey = this.apiKey, onStatus = onStatus)
    }

    fun solveFromBitmap(
        bitmap: Bitmap,
        apiKey: String = this.apiKey,
        onStatus: ((String) -> Unit)? = null
    ): String? {
        return detectQuizAndOptions(bitmap = bitmap, apiKey = apiKey, onStatus = onStatus).answer
    }

    fun detectQuizAndOptions(
        bitmap: Bitmap,
        apiKey: String = this.apiKey,
        onStatus: ((String) -> Unit)? = null
    ): QuizDetectionResult {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            onStatus?.invoke("API Key kosong")
            return QuizDetectionResult(statusDetail = "API Key kosong")
        }

        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            onStatus?.invoke("Bitmap tidak valid")
            return QuizDetectionResult(statusDetail = "Bitmap tidak valid")
        }

        val base64Image = bitmapToBase64(bitmap)

        for (model in candidateModels) {
            onStatus?.invoke("Cek $model...")
            val callResult = requestGemini(
                model = model,
                apiKey = cleanKey,
                base64Image = base64Image
            )

            when {
                callResult.detection != null && callResult.detection.answer != null -> {
                    return callResult.detection
                }
                callResult.statusCode == 503 || callResult.statusCode == 404 -> {
                    continue
                }
                callResult.statusCode == 429 -> {
                    onStatus?.invoke("API Error 429")
                    return QuizDetectionResult(statusDetail = "API Error 429")
                }
                callResult.statusCode != null -> {
                    val msg = "API Error ${callResult.statusCode}"
                    onStatus?.invoke(msg)
                    return QuizDetectionResult(statusDetail = msg)
                }
                else -> {
                    val msg = callResult.errorMessage ?: "Gagal baca respons"
                    onStatus?.invoke(msg)
                    return QuizDetectionResult(statusDetail = msg)
                }
            }
        }

        onStatus?.invoke("Semua model gagal")
        return QuizDetectionResult(statusDetail = "Semua model gagal")
    }

    private data class GeminiCallResult(
        val detection: QuizDetectionResult? = null,
        val statusCode: Int? = null,
        val errorMessage: String? = null
    )

    private fun requestGemini(
        model: String,
        apiKey: String,
        base64Image: String
    ): GeminiCallResult {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
        var connection: HttpURLConnection? = null

        return try {
            val inlineData = JSONObject().apply {
                put("mime_type", "image/jpeg")
                put("data", base64Image)
            }
            val imagePart = JSONObject().apply {
                put("inline_data", inlineData)
            }
            val textPart = JSONObject().apply {
                put(
                    "text",
                    "Jawab soal pilihan ganda pada gambar ini. Balas HANYA dengan satu huruf kapital saja: A, B, C, atau D."
                )
            }
            val contentObj = JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(imagePart)
                    put(textPart)
                })
            }
            val generationConfig = JSONObject().apply {
                put("temperature", 0.0)
                put("maxOutputTokens", 16)
            }
            val payload = JSONObject().apply {
                put("contents", JSONArray().apply { put(contentObj) })
                put("generationConfig", generationConfig)
            }

            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4_000
                readTimeout = 6_000
                doOutput = true
                setRequestProperty("x-goog-api-key", apiKey)
                setRequestProperty("Content-Type", "application/json")
            }

            OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.let { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { it.readText() }
            }.orEmpty()

            if (code !in 200..299) {
                return GeminiCallResult(statusCode = code)
            }

            val rawText = extractCandidateText(body)
            val option = extractOptionLetter(rawText)
            GeminiCallResult(
                detection = QuizDetectionResult(
                    answer = option,
                    statusDetail = if (option == null) "Jawaban belum terdeteksi" else null
                ),
                statusCode = code,
                errorMessage = if (option == null) "Jawaban belum terdeteksi" else null
            )
        } catch (e: Exception) {
            GeminiCallResult(
                statusCode = null,
                errorMessage = e.javaClass.simpleName.takeIf { it.isNotBlank() } ?: "Error jaringan"
            )
        } finally {
            connection?.disconnect()
        }
    }

    private fun extractCandidateText(rawJson: String): String {
        val root = JSONObject(rawJson)
        val candidates = root.optJSONArray("candidates") ?: return ""
        val first = candidates.optJSONObject(0) ?: return ""
        val content = first.optJSONObject("content") ?: return ""
        val parts = content.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val t = part.optString("text", "")
            if (t.isNotBlank()) sb.append(t).append(" ")
        }
        return sb.toString().trim()
    }

    private fun extractOptionLetter(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val upper = trimmed.uppercase()
        if (upper in listOf("A", "B", "C", "D")) return upper

        val match = Regex("(?:^|[^A-Za-z])([A-Da-d])(?:[^A-Za-z]|$)").find(trimmed)
        return match?.groupValues?.get(1)?.uppercase()
    }

    private fun bitmapToBase64(bitmap: Bitmap): String {
        val scaled = scaleDownIfNeeded(bitmap, maxDimension = 1024)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 75, out)
        if (scaled !== bitmap && !scaled.isRecycled) {
            scaled.recycle()
        }
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= maxDimension && h <= maxDimension) return bitmap

        val ratio = w.toFloat() / h.toFloat()
        val newW: Int
        val newH: Int
        if (ratio >= 1f) {
            newW = maxDimension
            newH = (maxDimension / ratio).toInt().coerceAtLeast(1)
        } else {
            newH = maxDimension
            newW = (maxDimension * ratio).toInt().coerceAtLeast(1)
        }
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }
}
