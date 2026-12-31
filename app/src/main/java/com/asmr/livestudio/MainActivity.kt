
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
import android.widget.*
import android.app.AlertDialog
import android.content.Context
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
import java.net.URLEncoder
import java.time.Instant
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var controls: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var youtubeStatus: TextView
    private lateinit var focusCircle: FocusCircle

    private var camera: Camera? = null
    private var controlsVisible = true
    private var youtubeAccessToken: String? = null

    private var liveBroadcastId: String? = null
    private var liveStreamId: String? = null
    private var rtmpAddress: String? = null
    private var streamKey: String? = null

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
                    showMessage("${e.message}")
                }

            } else {

                youtubeStatus.text = "Authorization cancelled"

                showMessage(
                    "Google returned no authorization data"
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
        previewView.scaleType =
            PreviewView.ScaleType.FILL_CENTER

        root.addView(
            previewView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // FOCUS INDICATOR OVERLAY

        focusCircle = FocusCircle(this)
        focusCircle.isClickable = false
        focusCircle.isFocusable = false

        root.addView(
            focusCircle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // TAP PREVIEW TO FOCUS

        previewView.setOnTouchListener { _, event ->

            if (event.action == MotionEvent.ACTION_UP) {

                val x = event.x
                val y = event.y

                val point =
                    previewView.meteringPointFactory.createPoint(
                        x,
                        y
                    )

                focusAt(point, x, y)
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

        // FOCUS BUTTONS

        val focusRow = LinearLayout(this)
        focusRow.orientation = LinearLayout.HORIZONTAL

        val lockButton = Button(this)
        lockButton.text = "FOCUS + AE LOCK"

        lockButton.setOnClickListener {

            val x = previewView.width / 2f
            val y = previewView.height / 2f

            val point =
                previewView.meteringPointFactory.createPoint(
                    x,
                    y
                )

            focusAt(point, x, y)
        }

        val autoButton = Button(this)
        autoButton.text = "AUTO"

        autoButton.setOnClickListener {

            camera?.cameraControl?.cancelFocusAndMetering()
            camera?.cameraControl?.setExposureCompensationIndex(0)

            focusCircle.resetFocusIndicator()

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

        // EXPOSURE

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

                override fun onStartTrackingTouch(
                    seekBar: SeekBar?
                ) {}

                override fun onStopTrackingTouch(
                    seekBar: SeekBar?
                ) {}
            }
        )

        // ZOOM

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

                    zoomLabel.text =
                        "ZOOM: %.1fx".format(ratio)
                }

                override fun onStartTrackingTouch(
                    seekBar: SeekBar?
                ) {}

                override fun onStopTrackingTouch(
                    seekBar: SeekBar?
                ) {}
            }
        )

        // YOUTUBE SECTION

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

        // CREATE LIVE EVENT BUTTON

        val createLiveButton = Button(this)
        createLiveButton.text = "CREATE YOUTUBE LIVE EVENT"

        createLiveButton.setOnClickListener {
            showCreateLiveDialog()
        }

        controls.addView(createLiveButton)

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

    // GOOGLE AUTHENTICATION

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

                youtubeStatus.text =
                    "Google connection failed"

                if (error is ApiException) {
                    showMessage(
                        "Google Error Code: ${error.statusCode}"
                    )
                } else {
                    showMessage("${error.message}")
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

    // CHECK YOUTUBE CHANNEL

    private fun checkYouTubeChannel(token: String) {

        Thread {

            var connection: HttpURLConnection? = null

            try {
                val url = URL(
                    "https://www.googleapis.com/youtube/v3/channels?part=snippet&mine=true"
                )

                connection =
                    url.openConnection() as HttpURLConnection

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

    // LIVE EVENT DIALOG

    private fun showCreateLiveDialog() {

        if (youtubeAccessToken.isNullOrEmpty()) {
            showMessage("First connect your YouTube account")
            return
        }

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.setPadding(30, 20, 30, 10)

        val titleInput = EditText(this)
        titleInput.hint = "Live Title"
        titleInput.setSingleLine(true)
        layout.addView(titleInput)

        val descriptionInput = EditText(this)
        descriptionInput.hint = "Live Description"
        layout.addView(descriptionInput)

        val privacySpinner = Spinner(this)

        val options = listOf(
            "Public",
            "Unlisted",
            "Private"
        )

        privacySpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            options
        )

        layout.addView(privacySpinner)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Create YouTube Live")
            .setView(layout)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("CREATE", null)
            .create()

        dialog.setOnShowListener {

            dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener {

                    val title =
                        titleInput.text.toString().trim()

                    val description =
                        descriptionInput.text.toString().trim()

                    if (title.isEmpty()) {
                        titleInput.error = "Enter Live Title"
                        return@setOnClickListener
                    }

                    if (title.length > 100) {
                        titleInput.error =
                            "Maximum 100 characters"
                        return@setOnClickListener
                    }

                    val privacy = when (
                        privacySpinner.selectedItemPosition
                    ) {
                        0 -> "public"
                        1 -> "unlisted"
                        else -> "private"
                    }

                    dialog.dismiss()

                    createYouTubeLiveEvent(
                        title,
                        description,
                        privacy
                    )
                }
        }

        dialog.show()
    }

    // CREATE YOUTUBE BROADCAST AND STREAM

    private fun createYouTubeLiveEvent(
        title: String,
        description: String,
        privacy: String
    ) {

        val token = youtubeAccessToken

        if (token.isNullOrEmpty()) {
            showMessage("Connect YouTube first")
            return
        }

        youtubeStatus.text =
            "Creating YouTube Live Event..."

        Thread {

            try {

                // STEP 1: CREATE BROADCAST

                val broadcastBody = JSONObject().apply {

                    put("snippet", JSONObject().apply {
                        put("title", title)
                        put("description", description)

                        put(
                            "scheduledStartTime",
                            Instant.now()
                                .plusSeconds(600)
                                .toString()
                        )
                    })

                    put("status", JSONObject().apply {
                        put("privacyStatus", privacy)
                    })

                    put("contentDetails", JSONObject().apply {
                        put("enableAutoStart", false)
                        put("enableAutoStop", false)
                        put("enableDvr", true)
                        put("recordFromStart", true)
                    })
                }

                val broadcastResponse = apiPost(
                    "https://www.googleapis.com/youtube/v3/liveBroadcasts?part=snippet,status,contentDetails",
                    token,
                    broadcastBody
                )

                val broadcastId =
                    broadcastResponse.getString("id")

                liveBroadcastId = broadcastId

                // STEP 2: CREATE STREAM

                val streamBody = JSONObject().apply {

                    put("snippet", JSONObject().apply {
                        put("title", "$title Stream")
                    })

                    put("cdn", JSONObject().apply {
                        put("frameRate", "30fps")
                        put("ingestionType", "rtmp")
                        put("resolution", "720p")
                    })

                    put("contentDetails", JSONObject().apply {
                        put("isReusable", true)
                    })
                }

                val streamResponse = apiPost(
                    "https://www.googleapis.com/youtube/v3/liveStreams?part=snippet,cdn,contentDetails",
                    token,
                    streamBody
                )

                val streamId =
                    streamResponse.getString("id")

                liveStreamId = streamId

                val ingestionInfo = streamResponse
                    .getJSONObject("cdn")
                    .getJSONObject("ingestionInfo")

                val address =
                    ingestionInfo.getString("ingestionAddress")

                val key =
                    ingestionInfo.getString("streamName")

                // STEP 3: BIND BROADCAST AND STREAM

                val bindUrl =
                    "https://www.googleapis.com/youtube/v3/liveBroadcasts/bind" +
                    "?id=${encode(broadcastId)}" +
                    "&streamId=${encode(streamId)}" +
                    "&part=id,snippet,contentDetails"

                apiPost(
                    bindUrl,
                    token,
                    null
                )

                rtmpAddress = address
                streamKey = key

                runOnUiThread {

                    youtubeStatus.text =
                        "Live Event Created Successfully"

                    showMessage(
                        "YouTube Live Event Created and Stream Connected!"
                    )
                }

            } catch (e: Exception) {

                runOnUiThread {

                    youtubeStatus.text =
                        "Live Event Creation Failed"

                    showMessage(
                        "YouTube Error: ${e.message}"
                    )
                }
            }

        }.start()
    }

    // API POST REQUEST

    private fun apiPost(
        urlString: String,
        token: String,
        body: JSONObject?
    ): JSONObject {

        val connection =
            URL(urlString).openConnection() as HttpURLConnection

        try {

            connection.requestMethod = "POST"
            connection.doOutput = true

            connection.setRequestProperty(
                "Authorization",
                "Bearer $token"
            )

            if (body != null) {

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json"
                )

                connection.outputStream.use {
                    it.write(
                        body.toString()
                            .toByteArray(Charsets.UTF_8)
                    )
                }
            }

            connection.connectTimeout = 20000
            connection.readTimeout = 20000

            val responseCode = connection.responseCode

            val responseText =
                if (responseCode in 200..299) {

                    connection.inputStream.bufferedReader().use {
                        it.readText()
                    }

                } else {

                    connection.errorStream
                        ?.bufferedReader()
                        ?.use { it.readText() }
                        ?: "HTTP Error: $responseCode"
                }

            if (responseCode !in 200..299) {
                throw IOException(
                    "YouTube API Error $responseCode: $responseText"
                )
            }

            return if (responseText.isBlank()) {
                JSONObject()
            } else {
                JSONObject(responseText)
            }

        } finally {
            connection.disconnect()
        }
    }

    private fun encode(value: String): String {
        return URLEncoder.encode(value, "UTF-8")
    }

    // FOCUS LOCK

    private fun focusAt(
        point: MeteringPoint,
        x: Float,
        y: Float
    ) {

        val activeCamera = camera

        if (activeCamera == null) {
            statusText.text = "CAMERA NOT READY"
            return
        }

        focusCircle.showFocusing(x, y)
        statusText.text = "FOCUSING..."

        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or
                FocusMeteringAction.FLAG_AE
        )
            .disableAutoCancel()
            .build()

        val future = activeCamera.cameraControl
            .startFocusAndMetering(action)

        future.addListener({

            try {

                val result = future.get()

                if (result.isFocusSuccessful) {

                    focusCircle.showLocked(x, y)
                    statusText.text = "FOCUS LOCKED"

                } else {

                    focusCircle.showFailed(x, y)
                    statusText.text = "FOCUS NOT CONFIRMED"
                }

            } catch (e: Exception) {

                focusCircle.showFailed(x, y)
                statusText.text = "FOCUS ERROR"
            }

        }, ContextCompat.getMainExecutor(this))
    }

    // CAMERA

    private fun startCamera() {

        val future =
            ProcessCameraProvider.getInstance(this)

        future.addListener({

            val provider = future.get()

            val preview = Preview.Builder().build()

            preview.surfaceProvider =
                previewView.surfaceProvider

            try {

                provider.unbindAll()

                camera = provider.bindToLifecycle(
                    this,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview
                )

                statusText.text = "AUTO EXPOSURE"

            } catch (e: Exception) {

                showMessage(
                    "Camera Error: ${e.message}"
                )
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

    // FOCUS CIRCLE DISPLAY

    class FocusCircle(context: Context) : View(context) {

        private var focusX = 0f
        private var focusY = 0f

        private var focusState = "HIDDEN"

        private val paint = Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            isAntiAlias = true
        }

        private val textPaint = Paint().apply {
            color = Color.YELLOW
            textSize = 28f
            textAlign = Paint.Align.CENTER
            isAntiAlias = true
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        fun showFocusing(x: Float, y: Float) {
            focusX = x
            focusY = y
            focusState = "FOCUSING"
            invalidate()
        }

        fun showLocked(x: Float, y: Float) {
            focusX = x
            focusY = y
            focusState = "LOCKED"
            invalidate()
        }

        fun showFailed(x: Float, y: Float) {
            focusX = x
            focusY = y
            focusState = "FAILED"
            invalidate()
        }

        // RENAMED TO AVOID ANDROID VIEW METHOD CONFLICT

        fun resetFocusIndicator() {
            focusState = "HIDDEN"
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            if (focusState == "HIDDEN") return

            paint.color = when (focusState) {
                "FAILED" -> Color.RED
                else -> Color.YELLOW
            }

            paint.alpha = 255

            canvas.drawCircle(
                focusX,
                focusY,
                45f,
                paint
            )

            canvas.drawLine(
                focusX - 12f,
                focusY,
                focusX + 12f,
                focusY,
                paint
            )

            canvas.drawLine(
                focusX,
                focusY - 12f,
                focusX,
                focusY + 12f,
                paint
            )

            val label = when (focusState) {
                "FOCUSING" -> "FOCUSING"
                "LOCKED" -> "LOCK"
                "FAILED" -> "FAILED"
                else -> ""
            }

            textPaint.color = when (focusState) {
                "FAILED" -> Color.RED
                else -> Color.YELLOW
            }

            canvas.drawText(
                label,
                focusX,
                focusY + 75f,
                textPaint
            )
        }
    }
}
