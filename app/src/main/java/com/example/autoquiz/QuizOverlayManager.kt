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
    private val onToggleAuto: () -> Unit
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
    private var toggleButton: Button? = null
    private val markerViews = mutableMapOf<String, View>()
    private val markerParams = mutableMapOf<String, WindowManager.LayoutParams>()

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
            text = "Overlay siap"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        statusView = tv

        val btn = Button(context).apply {
            text = "AUTO"
            textSize = 12f
            setOnClickListener { onToggleAuto() }
        }
        toggleButton = btn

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

    fun updateMarkerPositions(coords: Map<String, Pair<Float, Float>>) {
        val sizePx = markerSizePx
        statusView?.post {
            for ((label, ratio) in coords) {
                val view = markerViews[label] ?: continue
                val params = markerParams[label] ?: continue

                val clampedXRatio = ratio.first.coerceIn(0.05f, 0.95f)
                val clampedYRatio = ratio.second.coerceIn(0.05f, 0.95f)
                optionCoords[label] = clampedXRatio to clampedYRatio

                params.x = (clampedXRatio * metrics.widthPixels - sizePx / 2f)
                    .toInt()
                    .coerceIn(0, (metrics.widthPixels - sizePx).coerceAtLeast(0))
                params.y = (clampedYRatio * metrics.heightPixels - sizePx / 2f)
                    .toInt()
                    .coerceIn(0, (metrics.heightPixels - sizePx).coerceAtLeast(0))

                try {
                    wm.updateViewLayout(view, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    fun setMarkersVisible(visible: Boolean) {
        val targetVisibility = if (visible) View.VISIBLE else View.INVISIBLE
        statusView?.post {
            markerViews.values.forEach { view ->
                if (view.visibility != targetVisibility) {
                    view.visibility = targetVisibility
                }
            }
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

        markerParams[label] = params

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
        toggleButton?.post {
            toggleButton?.text = if (running) "STOP" else "AUTO"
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
        toggleButton = null

        markerViews.values.forEach { view ->
            try {
                wm.removeView(view)
            } catch (_: Exception) {
            }
        }
        markerViews.clear()
        markerParams.clear()
    }
}
