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
    private val onStatusUpdate: (String) -> Unit,
    private val onOptionsDetected: ((Map<String, Pair<Float, Float>>) -> Unit)? = null
) {
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)

    @Volatile
    private var running = false
    private var baseInterval = 2500L
    private var currentInterval = 2500L
    private var lastValidBitmap: Bitmap? = null

    private val loopRunnable = object : Runnable {
        override fun run() {
            if (!running) return

            if (inFlight.compareAndSet(false, true)) {
                executor.execute {
                    var freshBmp: Bitmap? = null
                    var bmpToAnalyze: Bitmap? = null
                    var isCachedFallback = false

                    try {
                        if (!running) return@execute
                        onStatusUpdate("Mengambil layar...")
                        freshBmp = captureScreen()

                        if (freshBmp != null && !freshBmp.isRecycled) {
                            lastValidBitmap?.let { old ->
                                if (!old.isRecycled && old !== freshBmp) {
                                    old.recycle()
                                }
                            }
                            lastValidBitmap = freshBmp.copy(freshBmp.config ?: Bitmap.Config.ARGB_8888, false)
                            bmpToAnalyze = freshBmp
                        } else {
                            val cached = lastValidBitmap
                            if (cached != null && !cached.isRecycled) {
                                bmpToAnalyze = cached
                                isCachedFallback = true
                                onStatusUpdate("Memakai frame terakhir...")
                            } else {
                                onStatusUpdate("Menunggu frame layar...")
                            }
                        }

                        if (bmpToAnalyze != null && !bmpToAnalyze.isRecycled) {
                            onStatusUpdate("Menganalisis soal...")
                            val result = solver.detectQuizAndOptions(
                                bitmap = bmpToAnalyze,
                                onStatus = onStatusUpdate
                            )

                            if (result.optionCoords.isNotEmpty()) {
                                optionCoords.putAll(result.optionCoords)
                                onOptionsDetected?.invoke(result.optionCoords)
                            }

                            val answer = result.answer
                            if (answer != null) {
                                currentInterval = baseInterval
                                onStatusUpdate("Jawaban: $answer")
                                if (autoClick) {
                                    clickOption(answer)
                                }
                            } else {
                                val detail = result.statusDetail ?: "Jawaban belum terdeteksi"
                                if (detail.contains("429")) {
                                    currentInterval = (currentInterval + 1500L).coerceAtMost(6500L)
                                }
                                onStatusUpdate(detail)
                            }
                        }
                    } catch (e: Exception) {
                        onStatusUpdate("Error: ${e.message ?: "gagal proses"}")
                    } finally {
                        if (!isCachedFallback && freshBmp != null && !freshBmp.isRecycled) {
                            freshBmp.recycle()
                        }
                        inFlight.set(false)
                        if (running) {
                            handler.postDelayed(this, currentInterval)
                        }
                    }
                }
            } else if (running) {
                handler.postDelayed(this, currentInterval)
            }
        }
    }

    private fun clickOption(option: String) {
        val ratio = optionCoords[option] ?: return
        val service = QuizAccessibilityService.instance ?: run {
            onStatusUpdate("Jawaban $option (Accessibility aktifkan)")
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

    fun startLoop(intervalMs: Long = 2500L) {
        if (running) return
        running = true
        baseInterval = intervalMs.coerceAtLeast(1500L)
        currentInterval = baseInterval
        handler.removeCallbacks(loopRunnable)
        handler.post(loopRunnable)
    }

    fun stopLoop() {
        running = false
        handler.removeCallbacks(loopRunnable)
        executor.execute {
            lastValidBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            lastValidBitmap = null
        }
    }
}
