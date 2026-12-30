package com.asmr.livestudio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.FrameLayout
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private var camera: Camera? = null

    private var exposureHeld = false
    private var savedExposure = 0

    private lateinit var exposureText: TextView
    private lateinit var zoomText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        createInterface()

        if (hasPermissions()) {
            startCamera()
        } else {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.CAMERA,
                    Manifest.permission.RECORD_AUDIO
                ),
                100
            )
        }
    }

    private fun hasPermissions(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun createInterface() {

        val mainLayout = LinearLayout(this)
        mainLayout.orientation = LinearLayout.VERTICAL
        mainLayout.setBackgroundColor(Color.BLACK)

        val cameraFrame = FrameLayout(this)

        previewView = PreviewView(this)
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER

        cameraFrame.addView(
            previewView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val circle = FocusCircle(this)

        cameraFrame.addView(
            circle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        mainLayout.addView(
            cameraFrame,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        val controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.setPadding(12, 8, 12, 8)

        val lockButton = Button(this)
        lockButton.text = "LOCK FOCUS"
        lockButton.setOnClickListener { lockFocus() }
        controls.addView(lockButton)

        val unlockButton = Button(this)
        unlockButton.text = "UNLOCK FOCUS"
        unlockButton.setOnClickListener {
            camera?.cameraControl?.cancelFocusAndMetering()
            Toast.makeText(this, "Focus Unlocked", Toast.LENGTH_SHORT).show()
        }
        controls.addView(unlockButton)

        exposureText = TextView(this)
        exposureText.setTextColor(Color.WHITE)
        exposureText.text = "Exposure"
        controls.addView(exposureText)

        val exposureSeek = SeekBar(this)
        controls.addView(exposureSeek)

        exposureSeek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser && !exposureHeld) {
                        val range = camera?.cameraInfo
                            ?.exposureState
                            ?.exposureCompensationRange ?: return

                        val index = range.lower + progress

                        camera?.cameraControl
                            ?.setExposureCompensationIndex(index)

                        exposureText.text = "Exposure: $index"
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }
        )

        val exposureButton = Button(this)
        exposureButton.text = "HOLD EXPOSURE"
        exposureButton.setOnClickListener {

            val state = camera?.cameraInfo?.exposureState ?: return@setOnClickListener

            if (!exposureHeld) {
                savedExposure = state.exposureCompensationIndex
                exposureHeld = true
                exposureButton.text = "RELEASE EXPOSURE"
                Toast.makeText(this, "Exposure Held", Toast.LENGTH_SHORT).show()
            } else {
                exposureHeld = false
                exposureButton.text = "HOLD EXPOSURE"
                Toast.makeText(this, "Exposure Released", Toast.LENGTH_SHORT).show()
            }
        }
        controls.addView(exposureButton)

        zoomText = TextView(this)
        zoomText.setTextColor(Color.WHITE)
        zoomText.text = "Zoom: 1.0x"
        controls.addView(zoomText)

        val zoomSeek = SeekBar(this)
        zoomSeek.max = 100
        zoomSeek.progress = 0
        controls.addView(zoomSeek)

        zoomSeek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser) {
                        val state = camera?.cameraInfo?.zoomState?.value ?: return

                        val min = state.minZoomRatio
                        val max = state.maxZoomRatio

                        val ratio = min + (max - min) * progress / 100f

                        camera?.cameraControl?.setZoomRatio(ratio)

                        zoomText.text = "Zoom: %.1fx".format(ratio)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }
        )

        mainLayout.addView(controls)

        setContentView(mainLayout)
    }

    private fun startCamera() {

        val future = ProcessCameraProvider.getInstance(this)

        future.addListener({

            val provider = future.get()

            val preview = Preview.Builder().build()
            preview.surfaceProvider = previewView.surfaceProvider

            try {
                provider.unbindAll()

                camera = provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview
                )

            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Camera Error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun lockFocus() {

        val point = previewView.meteringPointFactory.createPoint(
            previewView.width / 2f,
            previewView.height / 2f
        )

        val action = FocusMeteringAction.Builder(point)
            .disableAutoCancel()
            .build()

        camera?.cameraControl?.startFocusAndMetering(action)

        Toast.makeText(
            this,
            "Focus Lock Requested",
            Toast.LENGTH_SHORT
        ).show()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == 100 && hasPermissions()) {
            startCamera()
        } else {
            Toast.makeText(
                this,
                "Camera and Microphone permissions required",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    class FocusCircle(context: android.content.Context) : View(context) {

        private val paint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f
            alpha = 180
            isAntiAlias = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            val x = width / 2f
            val y = height / 2f

            canvas.drawCircle(x, y, 45f, paint)
        }
    }
}
