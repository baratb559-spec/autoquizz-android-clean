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
        var collectedCoords = emptyMap<String, Pair<Float, Float>>()
        var sawRateLimit = false

        for (model in candidateModels) {
            var attempt = 0
            while (attempt < 2) {
                attempt++
                val callResult = requestGemini(
                    model = model,
                    apiKey = cleanKey,
                    base64Image = base64Image
                )

                val currentCoords = callResult.detection?.optionCoords.orEmpty()
                if (currentCoords.isNotEmpty()) {
                    collectedCoords = currentCoords
                }

                when {
                    callResult.detection != null && callResult.detection.answer != null -> {
                        return callResult.detection.copy(
                            optionCoords = if (currentCoords.isNotEmpty()) currentCoords else collectedCoords
                        )
                    }
                    callResult.statusCode == 503 && attempt == 1 -> {
                        onStatus?.invoke("Server padat (503), coba ulang...")
                        try {
                            Thread.sleep(500L)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return QuizDetectionResult(
                                optionCoords = collectedCoords,
                                statusDetail = "Dihentikan"
                            )
                        }
                    }
                    callResult.statusCode == 503 || callResult.statusCode == 404 -> {
                        onStatus?.invoke("Model $model (${callResult.statusCode}), ganti model...")
                        break
                    }
                    callResult.statusCode == 429 -> {
                        sawRateLimit = true
                        onStatus?.invoke("Limit API (429), ganti model/jeda...")
                        try {
                            Thread.sleep(1500L)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            return QuizDetectionResult(
                                optionCoords = collectedCoords,
                                statusDetail = "API Error 429"
                            )
                        }
                        break
                    }
                    callResult.statusCode != null -> {
                        val msg = "API Error ${callResult.statusCode}"
                        onStatus?.invoke(msg)
                        return QuizDetectionResult(
                            optionCoords = collectedCoords,
                            statusDetail = msg
                        )
                    }
                    collectedCoords.isNotEmpty() -> {
                        val msg = callResult.errorMessage ?: "Jawaban belum terdeteksi"
                        onStatus?.invoke(msg)
                        return QuizDetectionResult(
                            optionCoords = collectedCoords,
                            statusDetail = msg
                        )
                    }
                    else -> {
                        val msg = callResult.errorMessage ?: "Gagal baca respons"
                        onStatus?.invoke(msg)
                        return QuizDetectionResult(
                            optionCoords = collectedCoords,
                            statusDetail = msg
                        )
                    }
                }
            }
        }

        val finalMsg = if (sawRateLimit) "API Error 429" else "Semua model gagal"
        onStatus?.invoke(finalMsg)
        return QuizDetectionResult(
            optionCoords = collectedCoords,
            statusDetail = finalMsg
        )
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
            val promptText = """
                Analisis gambar layar kuis pilihan ganda ini.
                1. Tentukan jawaban yang paling benar ("A", "B", "C", atau "D").
                2. Perkirakan posisi titik tengah masing-masing tombol/area pilihan "A", "B", "C", dan "D" pada gambar dalam rasio desimal 0.0 sampai 1.0 (x = horizontal dari kiri ke kanan, y = vertikal dari atas ke bawah).
                Balas HANYA dengan JSON valid tanpa markdown/backtick, format:
                {"answer":"B","options":{"A":{"x":0.25,"y":0.72},"B":{"x":0.75,"y":0.72},"C":{"x":0.25,"y":0.84},"D":{"x":0.75,"y":0.84}}}
                Jika opsi tidak terlihat atau jawaban belum pasti, isi null pada field yang tidak ada.
            """.trimIndent()

            val textPart = JSONObject().apply {
                put("text", promptText)
            }
            val contentObj = JSONObject().apply {
                put("parts", JSONArray().apply {
                    put(imagePart)
                    put(textPart)
                })
            }
            val generationConfig = JSONObject().apply {
                put("temperature", 0.0)
                put("maxOutputTokens", 180)
                put("responseMimeType", "application/json")
            }
            val payload = JSONObject().apply {
                put("contents", JSONArray().apply { put(contentObj) })
                put("generationConfig", generationConfig)
            }

            connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 12_000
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
            val parsed = parseDetectionResponse(rawText)
            GeminiCallResult(
                detection = parsed,
                statusCode = code,
                errorMessage = if (parsed.answer == null) "Jawaban belum terdeteksi" else null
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

    private fun parseDetectionResponse(rawText: String): QuizDetectionResult {
        val cleaned = rawText
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val coordsMap = mutableMapOf<String, Pair<Float, Float>>()
        var answerLetter: String? = null

        val jsonStart = cleaned.indexOf('{')
        val jsonEnd = cleaned.lastIndexOf('}')
        if (jsonStart >= 0 && jsonEnd > jsonStart) {
            val jsonSlice = cleaned.substring(jsonStart, jsonEnd + 1)
            try {
                val obj = JSONObject(jsonSlice)
                val rawAnswer = obj.optString("answer", "").trim()
                answerLetter = extractOptionLetter(rawAnswer)

                val optionsObj = obj.optJSONObject("options")
                if (optionsObj != null) {
                    for (label in listOf("A", "B", "C", "D")) {
                        val optObj = optionsObj.optJSONObject(label)
                            ?: optionsObj.optJSONObject(label.lowercase())
                        if (optObj != null && optObj.has("x") && optObj.has("y")) {
                            val xVal = optObj.optDouble("x", Double.NaN)
                            val yVal = optObj.optDouble("y", Double.NaN)
                            if (!xVal.isNaN() && !yVal.isNaN()) {
                                coordsMap[label] = (xVal.toFloat().coerceIn(0.05f, 0.95f)) to
                                    (yVal.toFloat().coerceIn(0.05f, 0.95f))
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Fallback ke ekstraksi huruf teks jika JSON tidak penuh
            }
        }

        if (answerLetter == null) {
            answerLetter = extractOptionLetter(cleaned)
        }

        return QuizDetectionResult(
            answer = answerLetter,
            optionCoords = coordsMap,
            statusDetail = if (answerLetter == null) "Jawaban belum terdeteksi" else null
        )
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
        val scaled = scaleDownIfNeeded(bitmap, maxDimension = 1280)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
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
