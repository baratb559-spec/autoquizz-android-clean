package com.example.autoquiz

import android.graphics.Bitmap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class QuizFlowManager(
    private val captureScreen: () -> Bitmap?,
    private val solver: ScreenQuizReaderSolver,
    private val optionCoords: MutableMap<String, Pair<Float, Float>>,
    private val autoClick: Boolean,
    private val onStatusUpdate: (String) -> Unit,
    private val onOptionsDetected: ((Map<String, Pair<Float, Float>>) -> Unit)? = null
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val inFlight = AtomicBoolean(false)

    fun solveOnce() {
        if (!inFlight.compareAndSet(false, true)) {
            onStatusUpdate("Masih memproses...")
            return
        }

        executor.execute {
            var freshBmp: Bitmap? = null
            try {
                onStatusUpdate("Ambil layar...")
                freshBmp = captureScreen()

                if (freshBmp == null || freshBmp.isRecycled) {
                    onStatusUpdate("Frame layar kosong")
                    return@execute
                }

                onStatusUpdate("Menganalisis...")
                val result = solver.detectQuizAndOptions(
                    bitmap = freshBmp,
                    onStatus = onStatusUpdate
                )

                val answer = result.answer
                if (answer != null) {
                    onStatusUpdate("JAWABAN: $answer")
                } else {
                    onStatusUpdate(result.statusDetail ?: "Belum terdeteksi")
                }
            } catch (e: Exception) {
                onStatusUpdate("Error: ${e.javaClass.simpleName}")
            } finally {
                if (freshBmp != null && !freshBmp.isRecycled) {
                    freshBmp.recycle()
                }
                inFlight.set(false)
            }
        }
    }

    fun startLoop(intervalMs: Long = 2500L) {
        solveOnce()
    }

    fun stopLoop() {
        // Tidak ada loop aktif pada mode 1-klik
    }
}
