package com.example.autoquiz

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager

class ScreenCapturer(
    private val context: Context,
    resultCode: Int,
    data: Intent
) {
    private val mediaProjection: MediaProjection?
    private val imageReader: ImageReader
    private val virtualDisplay: VirtualDisplay?
    private val width: Int
    private val height: Int

    @Volatile
    private var released = false

    init {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)

        width = metrics.widthPixels
        height = metrics.heightPixels
        val density = metrics.densityDpi

        val projectionManager =
            context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = projectionManager.getMediaProjection(resultCode, data)

        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                release()
            }
        }, Handler(Looper.getMainLooper()))

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "AutoQuizDisplay",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader.surface,
            null,
            Handler(Looper.getMainLooper())
        )
    }

    fun captureBitmap(): Bitmap? {
        if (released) return null
        val image = try {
            imageReader.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return null

        var rawBitmap: Bitmap? = null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = (rowStride - pixelStride * width).coerceAtLeast(0)
            val paddedWidth = (width + rowPadding / pixelStride.coerceAtLeast(1)).coerceAtLeast(1)

            rawBitmap = Bitmap.createBitmap(
                paddedWidth,
                height,
                Bitmap.Config.ARGB_8888
            )
            buffer.rewind()
            rawBitmap.copyPixelsFromBuffer(buffer)

            val cropped = Bitmap.createBitmap(rawBitmap, 0, 0, width, height)
            if (cropped !== rawBitmap) {
                rawBitmap.recycle()
                rawBitmap = null
            }
            cropped
        } catch (_: Exception) {
            rawBitmap?.recycle()
            null
        } finally {
            image.close()
        }
    }

    fun release() {
        if (released) return
        released = true
        try {
            virtualDisplay?.release()
        } catch (_: Exception) {
        }
        try {
            imageReader.close()
        } catch (_: Exception) {
        }
        try {
            mediaProjection?.stop()
        } catch (_: Exception) {
        }
    }
}
