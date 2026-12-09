package com.example.autoquiz

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

class QuizOverlayManager(
    private val context: Context,
    private val optionCoords: MutableMap<String, Pair<Float, Float>>,
    private val onCheckOnce: () -> Unit,
    private val onToggleAuto: (() -> Unit)? = null
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val metrics = DisplayMetrics().also {
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(it)
    }

    private val markerSizePx: Int
        get() = (44 * metrics.density).toInt().coerceAtLeast(80)

    private var controlView: View? = null
    private var statusView: TextView? = null
    private var actionButton: Button? = null
    private val markerViews = mutableMapOf<String, View>()

    private val overlayType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    fun show(coords: Map<String, Pair<Float, Float>>) {
        hide()

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 16, 20, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#CC121212"))
                cornerRadius = 20f
            }
        }

        val tv = TextView(context).apply {
            text = "Siap (tap CEK)"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        statusView = tv

        val btn = Button(context).apply {
            text = "CEK"
            textSize = 12f
            setOnClickListener {
                onCheckOnce()
                onToggleAuto?.invoke()
            }
        }
        actionButton = btn

        panel.addView(tv)
        panel.addView(btn)

        val controlParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 140
        }

        wm.addView(panel, controlParams)
        controlView = panel

        for (label in listOf("A", "B", "C", "D")) {
            val ratio = coords[label] ?: (0.5f to 0.5f)
            val marker = createDraggableMarker(label, ratio.first, ratio.second)
            markerViews[label] = marker
        }
    }

    private fun createDraggableMarker(label: String, xRatio: Float, yRatio: Float): View {
        val sizePx = markerSizePx
        val container = FrameLayout(context)
        val badge = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#DD1E88E5"))
            }
        }
        container.addView(badge, FrameLayout.LayoutParams(sizePx, sizePx))

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (xRatio * metrics.widthPixels - sizePx / 2f).toInt().coerceAtLeast(0)
            y = (yRatio * metrics.heightPixels - sizePx / 2f).toInt().coerceAtLeast(0)
        }

        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    params.x = (initialX + dx).coerceIn(0, (metrics.widthPixels - sizePx).coerceAtLeast(0))
                    params.y = (initialY + dy).coerceIn(0, (metrics.heightPixels - sizePx).coerceAtLeast(0))
                    wm.updateViewLayout(container, params)

                    val centerXRatio = ((params.x + sizePx / 2f) / metrics.widthPixels).coerceIn(0f, 1f)
                    val centerYRatio = ((params.y + sizePx / 2f) / metrics.heightPixels).coerceIn(0f, 1f)
                    optionCoords[label] = centerXRatio to centerYRatio
                    true
                }
                else -> false
            }
        }

        wm.addView(container, params)
        return container
    }

    fun updateStatus(msg: String) {
        statusView?.post {
            statusView?.text = msg
        }
    }

    fun setRunningState(running: Boolean) {
        actionButton?.post {
            actionButton?.text = if (running) "CEK..." else "CEK"
        }
    }

    fun hide() {
        controlView?.let {
            try {
                wm.removeView(it)
            } catch (_: Exception) {
            }
        }
        controlView = null
        statusView = null
        actionButton = null

        markerViews.values.forEach { view ->
            try {
                wm.removeView(view)
            } catch (_: Exception) {
            }
        }
        markerViews.clear()
    }
}
