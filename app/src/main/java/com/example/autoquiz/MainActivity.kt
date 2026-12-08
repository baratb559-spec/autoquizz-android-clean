package com.example.autoquiz

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var apiKeyInput: EditText
    private lateinit var autoClickSwitch: Switch
    private lateinit var statusTv: TextView

    private var capturer: ScreenCapturer? = null
    private var flowManager: QuizFlowManager? = null
    private var overlayManager: QuizOverlayManager? = null
    private var isAutoRunning = false

    private val optionCoords = mutableMapOf<String, Pair<Float, Float>>(
        "A" to (0.25f to 0.72f),
        "B" to (0.75f to 0.72f),
        "C" to (0.25f to 0.84f),
        "D" to (0.75f to 0.84f)
    )

    private val overlayPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (Settings.canDrawOverlays(this)) {
                requestScreenCapturePermission()
            } else {
                statusTv.text = "Status: Izin overlay diperlukan"
                Toast.makeText(this, "Aktifkan izin Tampilkan di atas aplikasi lain", Toast.LENGTH_LONG).show()
            }
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val apiKey = apiKeyInput.text.toString().trim()
                if (apiKey.isEmpty()) {
                    Toast.makeText(this, "Masukkan Gemini API Key dulu", Toast.LENGTH_SHORT).show()
                    return@registerForActivityResult
                }

                val serviceIntent = Intent(this, ScreenCaptureService::class.java)
                ContextCompat.startForegroundService(this, serviceIntent)

                window.decorView.postDelayed({
                    capturer?.release()
                    capturer = ScreenCapturer(applicationContext, result.resultCode, result.data!!)

                    val solver = ScreenQuizReaderSolver(apiKey = apiKey)
                    val enableClick = autoClickSwitch.isChecked

                    flowManager = QuizFlowManager(
                        captureScreen = { capturer?.captureBitmap() },
                        solver = solver,
                        optionCoords = optionCoords,
                        autoClick = enableClick,
                        onStatusUpdate = { msg ->
                            runOnUiThread {
                                statusTv.text = "Status: $msg"
                                overlayManager?.updateStatus(msg)
                            }
                        }
                    )

                    overlayManager?.hide()
                    overlayManager = QuizOverlayManager(
                        context = applicationContext,
                        optionCoords = optionCoords,
                        onToggleAuto = {
                            if (isAutoRunning) {
                                flowManager?.stopLoop()
                                isAutoRunning = false
                                overlayManager?.setRunningState(false)
                            } else {
                                flowManager?.startLoop(intervalMs = 1000L)
                                isAutoRunning = true
                                overlayManager?.setRunningState(true)
                            }
                        }
                    ).also {
                        it.show(optionCoords)
                    }

                    statusTv.text = "Status: Overlay aktif. Geser marker A-D lalu tekan AUTO"
                }, 300L)
            } else {
                statusTv.text = "Status: Izin tangkap layar ditolak"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        apiKeyInput = findViewById(R.id.apiKeyInput)
        autoClickSwitch = findViewById(R.id.autoClickSwitch)
        statusTv = findViewById(R.id.statusTv)

        val btnAccessibility: Button = findViewById(R.id.btnAccessibility)
        val btnStartOverlay: Button = findViewById(R.id.btnStartOverlay)

        btnAccessibility.setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        btnStartOverlay.setOnClickListener {
            checkAndStartCapture()
        }
    }

    private fun checkAndStartCapture() {
        val apiKey = apiKeyInput.text.toString().trim()
        if (apiKey.isEmpty()) {
            Toast.makeText(this, "Masukkan Gemini API Key dulu", Toast.LENGTH_SHORT).show()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            overlayPermissionLauncher.launch(intent)
        } else {
            requestScreenCapturePermission()
        }
    }

    private fun requestScreenCapturePermission() {
        val manager = getSystemService(MediaProjectionManager::class.java)
        screenCaptureLauncher.launch(manager.createScreenCaptureIntent())
    }

    private fun stopAll() {
        isAutoRunning = false
        flowManager?.stopLoop()
        overlayManager?.hide()
        capturer?.release()
        stopService(Intent(this, ScreenCaptureService::class.java))
    }

    override fun onDestroy() {
        super.onDestroy()
        stopAll()
    }
}
