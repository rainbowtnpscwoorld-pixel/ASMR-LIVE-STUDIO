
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
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var controls: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var youtubeStatus: TextView

    private var camera: Camera? = null
    private var controlsVisible = true
    private var youtubeAccessToken: String? = null

    private val youtubeScope =
        "https://www.googleapis.com/auth/youtube"

    private val authorizationLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartIntentSenderForResult()
        ) { result ->

            val data = result.data

            if (data != null) {
                try {
                    val authResult =
                        Identity.getAuthorizationClient(this)
                            .getAuthorizationResultFromIntent(data)

                    handleAuthorizationResult(authResult)

                } catch (e: ApiException) {

                    youtubeStatus.text =
                        "Google API Error: ${e.statusCode}"

                    showMessage(
                        "Google Error: ${e.statusCode} ${e.statusMessage}"
                    )

                } catch (e: Exception) {

                    youtubeStatus.text = "Authorization failed"

                    showMessage(
                        "${e.javaClass.simpleName}: ${e.message}"
                    )
                }

            } else {

                youtubeStatus.text =
                    "Authorization cancelled: ${result.resultCode}"

                showMessage(
                    "Result Code: ${result.resultCode}. " +
                    "Google returned no result data."
                )
            }
        }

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

        root.addView(
            FocusCircle(this),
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

        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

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
            showMessage("Auto mode enabled")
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

        val youtubeTitle = TextView(this)
        youtubeTitle.text = "YOUTUBE LIVE STUDIO"
        youtubeTitle.setTextColor(Color.WHITE)
        youtubeTitle.textSize = 17f
        youtubeTitle.setPadding(0, 12, 0, 4)

        controls.addView(youtubeTitle)

        youtubeStatus = TextView(this)
        youtubeStatus.text = "YouTube: Not Connected"
        youtubeStatus.setTextColor(Color.WHITE)
        youtubeStatus.textSize = 14f

        controls.addView(youtubeStatus)

        val connectButton = Button(this)
        connectButton.text = "CONNECT YOUTUBE"

        connectButton.setOnClickListener {
            connectYouTube()
        }

        controls.addView(connectButton)

        root.addView(
            controls,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
            )
        )

        setContentView(root)
    }

    private fun connectYouTube() {

        youtubeStatus.text = "Connecting to Google..."

        val request = AuthorizationRequest.builder()
            .setRequestedScopes(
                listOf(Scope(youtubeScope))
            )
            .build()

        Identity.getAuthorizationClient(this)
            .authorize(request)
            .addOnSuccessListener { result ->

                if (result.hasResolution()) {

                    val pendingIntent = result.pendingIntent

                    if (pendingIntent != null) {

                        val intentRequest =
                            IntentSenderRequest.Builder(
                                pendingIntent.intentSender
                            ).build()

                        authorizationLauncher.launch(intentRequest)

                    } else {

                        youtubeStatus.text =
                            "Authorization unavailable"

                        showMessage(
                            "Google returned no authorization intent"
                        )
                    }

                } else {

                    handleAuthorizationResult(result)
                }
            }
            .addOnFailureListener { error ->

                youtubeStatus.text = "Google connection failed"

                if (error is ApiException) {
                    showMessage(
                        "Google Error Code: ${error.statusCode}, " +
                        "${error.statusMessage}"
                    )
                } else {
                    showMessage(
                        "${error.javaClass.simpleName}: ${error.message}"
                    )
                }
            }
    }

    private fun handleAuthorizationResult(
        result: AuthorizationResult
    ) {

        val token = result.accessToken

        if (token.isNullOrEmpty()) {
            youtubeStatus.text = "Access token not received"
            showMessage("Google did not return an access token")
            return
        }

        youtubeAccessToken = token

        youtubeStatus.text = "Checking YouTube channel..."

        checkYouTubeChannel(token)
    }

    private fun checkYouTubeChannel(token: String) {

        Thread {

            var connection: HttpURLConnection? = null

            try {
                val url = URL(
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true"
                )

                connection = url.openConnection() as HttpURLConnection

                connection.requestMethod = "GET"
                connection.setRequestProperty(
                    "Authorization",
                    "Bearer $token"
                )
                connection.connectTimeout = 15000
                connection.readTimeout = 15000

                val responseCode = connection.responseCode

                val response = if (responseCode in 200..299) {
                    connection.inputStream.bufferedReader().use {
                        it.readText()
                    }
                } else {
                    connection.errorStream?.bufferedReader()?.use {
                        it.readText()
                    } ?: "YouTube API error: $responseCode"
                }

                if (responseCode in 200..299) {

                    val json = JSONObject(response)
                    val items = json.getJSONArray("items")

                    if (items.length() > 0) {

                        val channelName = items
                            .getJSONObject(0)
                            .getJSONObject("snippet")
                            .getString("title")

                        runOnUiThread {
                            youtubeStatus.text =
                                "Connected: $channelName"

                            showMessage(
                                "YouTube connected successfully!"
                            )
                        }

                    } else {

                        runOnUiThread {
                            youtubeStatus.text =
                                "No YouTube channel found"
                        }
                    }

                } else {

                    runOnUiThread {
                        youtubeStatus.text =
                            "YouTube API error: $responseCode"

                        showMessage(response)
                    }
                }

            } catch (e: Exception) {

                runOnUiThread {
                    youtubeStatus.text = "Connection error"
                    showMessage(e.message ?: "Unknown error")
                }

            } finally {
                connection?.disconnect()
            }

        }.start()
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

        showMessage("Focus and exposure metering requested")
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
                showMessage("Camera Error: ${e.message}")
            }

        }, ContextCompat.getMainExecutor(this))
    }

    private fun showMessage(message: String) {
        Toast.makeText(
            this,
            message,
            Toast.LENGTH_LONG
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
            showMessage(
                "Camera and Microphone permissions required"
            )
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
