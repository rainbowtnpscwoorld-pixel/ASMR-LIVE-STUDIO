package com.asmr.livestudio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.MeteringPoint
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var controls: LinearLayout
    private lateinit var statusText: TextView

    private var camera: Camera? = null
    private var controlsVisible = true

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

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        previewView = PreviewView(this)
        previewView.scaleType = PreviewView.ScaleType.FILL_CENTER

        root.addView(
            previewView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val focusCircle = FocusCircle(this)

        root.addView(
            focusCircle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        previewView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                val point = previewView.meteringPointFactory
                    .createPoint(event.x, event.y)

                focusAt(point)
            }
            true
        }

        val topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(8, 8, 8, 8)

        val hideButton = Button(this)
        hideButton.text = "HIDE"

        hideButton.setOnClickListener {
            controlsVisible = !controlsVisible
            controls.visibility =
                if (controlsVisible) View.VISIBLE else View.GONE

            hideButton.text =
                if (controlsVisible) "HIDE" else "SHOW"
        }

        topBar.addView(hideButton)

        statusText = TextView(this)
        statusText.text = "AUTO EXPOSURE"
        statusText.setTextColor(Color.WHITE)
        statusText.textSize = 14f
        statusText.setPadding(12, 0, 0, 0)

        topBar.addView(statusText)

        val topParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP
        )

        root.addView(topBar, topParams)

        controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.setPadding(12, 8, 12, 12)
        controls.setBackgroundColor(0x99000000.toInt())

        val focusRow = LinearLayout(this)
        focusRow.orientation = LinearLayout.HORIZONTAL

        val lockButton = Button(this)
        lockButton.text = "FOCUS + AE LOCK"
        lockButton.setOnClickListener {
            val point = previewView.meteringPointFactory.createPoint(
                previewView.width / 2f,
                previewView.height / 2f
            )
            focusAt(point)
        }

        val autoButton = Button(this)
        autoButton.text = "AUTO"
        autoButton.setOnClickListener {
            camera?.cameraControl?.cancelFocusAndMetering()
            camera?.cameraControl?.setExposureCompensationIndex(0)
            statusText.text = "AUTO EXPOSURE"
            Toast.makeText(
                this,
                "Auto mode enabled",
                Toast.LENGTH_SHORT
            ).show()
        }

        focusRow.addView(
            lockButton,
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        focusRow.addView(
            autoButton,
            LinearLayout.LayoutParams(0, -2, 1f)
        )

        controls.addView(focusRow)

        val exposureLabel = TextView(this)
        exposureLabel.text = "EXPOSURE"
        exposureLabel.setTextColor(Color.WHITE)
        controls.addView(exposureLabel)

        val exposureSeek = SeekBar(this)
        controls.addView(exposureSeek)

        exposureSeek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (!fromUser) return

                    val range = camera?.cameraInfo
                        ?.exposureState
                        ?.exposureCompensationRange ?: return

                    val index = range.lower + progress

                    camera?.cameraControl
                        ?.setExposureCompensationIndex(index)

                    statusText.text = "EXPOSURE: $index"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }
        )

        val zoomLabel = TextView(this)
        zoomLabel.text = "ZOOM: 1.0x"
        zoomLabel.setTextColor(Color.WHITE)
        controls.addView(zoomLabel)

        val zoomSeek = SeekBar(this)
        zoomSeek.max = 100
        controls.addView(zoomSeek)

        zoomSeek.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (!fromUser) return

                    val state = camera?.cameraInfo
                        ?.zoomState?.value ?: return

                    val ratio = state.minZoomRatio +
                        (state.maxZoomRatio - state.minZoomRatio) *
                        progress / 100f

                    camera?.cameraControl?.setZoomRatio(ratio)

                    zoomLabel.text = "ZOOM: %.1fx".format(ratio)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }
        )

        root.addView(
            controls,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        setContentView(root)
    }

    private fun focusAt(point: MeteringPoint) {

        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or
                FocusMeteringAction.FLAG_AE
        )
            .disableAutoCancel()
            .build()

        camera?.cameraControl?.startFocusAndMetering(action)

        statusText.text = "FOCUS + EXPOSURE METERING"

        Toast.makeText(
            this,
            "Focus and exposure metering requested",
            Toast.LENGTH_SHORT
        ).show()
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

                statusText.text = "AUTO EXPOSURE"

            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    "Camera Error: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }

        }, ContextCompat.getMainExecutor(this))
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

            canvas.drawCircle(
                width / 2f,
                height / 2f,
                45f,
                paint
            )
        }
    }
}
