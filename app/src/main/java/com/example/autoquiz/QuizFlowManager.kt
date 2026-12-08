package com.example.autoquiz

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class QuizFlowManager(
    private val captureScreen: () -> Bitmap?,
    private val solver: ScreenQuizReaderSolver,
    private val optionCoords: MutableMap<String, Pair<Float, Float>>,
    private val autoClick: Boolean,
    private val onStatusUpdate: (String) -> Unit
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)

    @Volatile
    private var running = false
    private var interval = 1000L

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!running) return

            if (inFlight.compareAndSet(false, true)) {
                executor.execute {
                    var bmp: Bitmap? = null
                    try {
                        if (!running) return@execute
                        onStatusUpdate("Mengambil layar...")
                        bmp = captureScreen()
                        if (bmp == null) {
                            onStatusUpdate("Menunggu frame layar...")
                        } else {
                            onStatusUpdate("Menganalisis soal...")
                            val answer = solver.solveFromBitmap(
                                bitmap = bmp,
                                onStatus = onStatusUpdate
                            )
                            if (answer != null) {
                                onStatusUpdate("Jawaban: $answer")
                                if (autoClick) {
                                    clickOption(answer)
                                }
                            } else {
                                onStatusUpdate("Jawaban belum terdeteksi")
                            }
                        }
                    } catch (e: Exception) {
                        onStatusUpdate("Error: ${e.message ?: "gagal proses"}")
                    } finally {
                        if (bmp != null && !bmp.isRecycled) {
                            bmp.recycle()
                        }
                        inFlight.set(false)
                        if (running) {
                            handler.postDelayed(this, interval)
                        }
                    }
                }
            } else if (running) {
                handler.postDelayed(this, interval)
            }
        }
    }

    private fun clickOption(option: String) {
        val ratio = optionCoords[option] ?: return
        val service = QuizAccessibilityService.instance ?: run {
            onStatusUpdate("Jawaban $option (Accessibility belum aktif)")
            return
        }
        val wm = service.getSystemService(WindowManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        val x = ratio.first * metrics.widthPixels
        val y = ratio.second * metrics.heightPixels
        service.tapAt(x, y)
    }

    fun startLoop(intervalMs: Long = 1000L) {
        if (running) return
        running = true
        interval = intervalMs
        handler.removeCallbacks(loopRunnable)
        handler.post(loopRunnable)
    }

    fun stopLoop() {
        running = false
        handler.removeCallbacks(loopRunnable)
    }
}
