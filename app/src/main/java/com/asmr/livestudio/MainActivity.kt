
package com.asmr.livestudio

import android.Manifest
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import android.app.AlertDialog
import android.content.Context
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.utils.gl.AspectRatioMode
import com.pedro.library.rtmp.RtmpStream
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.io.IOException

class MainActivity : AppCompatActivity() {

    private lateinit var previewView: TextureView
    private lateinit var previewContainer: FrameLayout
    private lateinit var controls: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var youtubeStatus: TextView
    private lateinit var youtubeButton: Button
    private lateinit var focusCircle: FocusCircle
    private lateinit var liveButton: Button

    private var camera: Camera? = null
    private var cameraSource: FocusCameraXSource? = null
    private var rtmpStream: RtmpStream? = null

    private var streamingPrepared = false
    private var controlsVisible = true
    private var youtubeAccessToken: String? = null

    private var liveBroadcastId: String? = null
    private var liveStreamId: String? = null
    private var rtmpAddress: String? = null
    private var streamKey: String? = null

    private var isLiveStreaming = false
    private var isConnecting = false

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

                    youtubeButton.text = "YOUTUBE"
                    youtubeButton.isEnabled = true

                    showMessage(
                        "Google Error: ${e.statusCode} ${e.statusMessage}"
                    )

                } catch (e: Exception) {
                    youtubeStatus.text = "Authorization failed"
                    youtubeButton.text = "YOUTUBE"
                    youtubeButton.isEnabled = true
                    showMessage("${e.message}")
                }

            } else {
                youtubeStatus.text = "Authorization cancelled"
                youtubeButton.text = "YOUTUBE"
                youtubeButton.isEnabled = true
                showMessage("Google returned no authorization data")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestedOrientation =
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)

        createInterface()

        if (hasPermissions()) {
            setupStreaming()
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

    // FULL SCREEN PORTRAIT CAMERA INTERFACE

    private fun createInterface() {

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        previewContainer = FrameLayout(this)
        previewContainer.setBackgroundColor(Color.BLACK)

        previewView = TextureView(this)

        previewContainer.addView(
            previewView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        focusCircle = FocusCircle(this)
        focusCircle.isClickable = false
        focusCircle.isFocusable = false

        previewContainer.addView(
            focusCircle,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        previewView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_UP) {
                focusAt(event.x, event.y)
            }
            true
        }

        root.addView(
            previewContainer,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // TOP STATUS BAR

        val topBar = LinearLayout(this)
        topBar.orientation = LinearLayout.HORIZONTAL
        topBar.gravity = Gravity.CENTER_VERTICAL
        topBar.setPadding(dp(8), dp(5), dp(8), dp(5))
        topBar.setBackgroundColor(0x99000000.toInt())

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
        statusText.text = "CAMERA STARTING..."
        statusText.setTextColor(Color.WHITE)
        statusText.textSize = 13f
        statusText.setPadding(dp(10), 0, 0, 0)

        topBar.addView(
            statusText,
            LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        root.addView(
            topBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        )

        // BOTTOM CAMERA CONTROLS

        val controlsScroll = ScrollView(this)
        controlsScroll.isFillViewport = false
        controlsScroll.setBackgroundColor(0xCC000000.toInt())
        controlsScroll.isVerticalScrollBarEnabled = true

        controls = LinearLayout(this)
        controls.orientation = LinearLayout.VERTICAL
        controls.setPadding(dp(10), dp(6), dp(10), dp(8))

        // FOCUS BUTTONS

        val focusRow = LinearLayout(this)
        focusRow.orientation = LinearLayout.HORIZONTAL

        val lockButton = Button(this)
        lockButton.text = "FOCUS + AE LOCK"

        lockButton.setOnClickListener {
            focusAt(
                previewView.width / 2f,
                previewView.height / 2f
            )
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
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )

        focusRow.addView(
            autoButton,
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )

        controls.addView(focusRow)

        // EXPOSURE

        val exposureLabel = TextView(this)
        exposureLabel.text = "EXPOSURE"
        exposureLabel.setTextColor(Color.WHITE)
        controls.addView(exposureLabel)

        val exposureSeek = SeekBar(this)
        exposureSeek.max = 24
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

                    val steps = range.upper - range.lower
                    if (steps <= 0) return

                    val index =
                        range.lower + (steps * progress / 24)

                    camera?.cameraControl
                        ?.setExposureCompensationIndex(index)

                    statusText.text = "EXPOSURE: $index"
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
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

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            }
        )

        // YOUTUBE

        val youtubeTitle = TextView(this)
        youtubeTitle.text = "YOUTUBE LIVE STUDIO"
        youtubeTitle.setTextColor(Color.WHITE)
        youtubeTitle.textSize = 16f
        youtubeTitle.setPadding(0, dp(6), 0, dp(3))
        controls.addView(youtubeTitle)

        youtubeStatus = TextView(this)
        youtubeStatus.text = "YouTube: Not Connected"
        youtubeStatus.setTextColor(Color.WHITE)
        youtubeStatus.textSize = 13f
        controls.addView(youtubeStatus)

        youtubeButton = Button(this)
        youtubeButton.text = "YOUTUBE"

        youtubeButton.setOnClickListener {
            if (youtubeAccessToken.isNullOrEmpty()) {
                connectYouTube()
            } else {
                showCreateLiveDialog()
            }
        }

        controls.addView(
            youtubeButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            )
        )

        // LIVE BUTTON

        val liveButtonContainer = LinearLayout(this)
        liveButtonContainer.orientation = LinearLayout.HORIZONTAL
        liveButtonContainer.gravity = Gravity.CENTER
        liveButtonContainer.setPadding(0, dp(4), 0, dp(4))

        liveButton = Button(this)
        liveButton.text = "LIVE"
        liveButton.textSize = 14f
        liveButton.setTextColor(Color.WHITE)
        liveButton.isEnabled = false

        setLiveButtonColor(Color.RED)

        liveButtonContainer.addView(
            liveButton,
            LinearLayout.LayoutParams(dp(68), dp(68))
        )

        liveButton.setOnClickListener {
            if (isLiveStreaming) {
                stopLiveStreaming()
            } else if (!isConnecting) {
                startLiveStreaming()
            }
        }

        controls.addView(liveButtonContainer)

        controlsScroll.addView(
            controls,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        val screenHeight =
            resources.displayMetrics.heightPixels

        val controlsHeight =
            minOf(dp(300), (screenHeight * 0.46f).toInt())

        root.addView(
            controlsScroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                controlsHeight,
                Gravity.BOTTOM
            )
        )

        setContentView(root)
    }

    // ROOTENCODER SETUP

    private fun setupStreaming() {

        if (streamingPrepared) return

        try {
            statusText.text = "PREPARING PORTRAIT CAMERA..."

            val source = FocusCameraXSource(this)
            cameraSource = source

            val checker = object : ConnectChecker {

                override fun onConnectionStarted(url: String) {
                    runOnUiThread {
                        isConnecting = true
                        liveButton.text = "..."
                        liveButton.isEnabled = false
                        statusText.text = "CONNECTING TO YOUTUBE..."
                    }
                }

                override fun onConnectionSuccess() {
                    runOnUiThread {
                        isConnecting = false
                        isLiveStreaming = true
                        liveButton.text = "STOP"
                        liveButton.isEnabled = true
                        setLiveButtonColor(Color.rgb(0, 150, 70))
                        statusText.text = "RTMP CONNECTED"
                        showMessage(
                            "RTMP connected. Check YouTube Studio."
                        )
                    }
                }

                override fun onConnectionFailed(reason: String) {
                    runOnUiThread {
                        isConnecting = false
                        isLiveStreaming = false
                        liveButton.text = "LIVE"
                        liveButton.isEnabled =
                            !rtmpAddress.isNullOrEmpty() &&
                            !streamKey.isNullOrEmpty()
                        setLiveButtonColor(Color.RED)
                        statusText.text = "STREAM CONNECTION FAILED"
                        showMessage("Streaming error: $reason")
                    }
                }

                override fun onNewBitrate(bitrate: Long) {
                    runOnUiThread {
                        statusText.text =
                            "LIVE - ${bitrate / 1000} kbps"
                    }
                }

                override fun onDisconnect() {
                    runOnUiThread {
                        isConnecting = false
                        isLiveStreaming = false
                        liveButton.text = "LIVE"
                        liveButton.isEnabled =
                            !rtmpAddress.isNullOrEmpty() &&
                            !streamKey.isNullOrEmpty()
                        setLiveButtonColor(Color.RED)
                        statusText.text = "STREAM DISCONNECTED"
                    }
                }

                override fun onAuthError() {
                    runOnUiThread {
                        isConnecting = false
                        isLiveStreaming = false
                        liveButton.text = "LIVE"
                        liveButton.isEnabled =
                            !rtmpAddress.isNullOrEmpty() &&
                            !streamKey.isNullOrEmpty()
                        setLiveButtonColor(Color.RED)
                        statusText.text = "STREAM AUTH ERROR"
                        showMessage("YouTube stream authentication error")
                    }
                }

                override fun onAuthSuccess() {
                    runOnUiThread {
                        statusText.text = "STREAM AUTHENTICATED"
                    }
                }
            }

            val stream = RtmpStream(
                this,
                checker,
                source,
                MicrophoneSource()
            )

            rtmpStream = stream

            // PORTRAIT OUTPUT:
            // Encoder base size: 1280 x 720
            // Rotation: 90 degrees
            // Final video orientation: 720 x 1280

            val videoReady = stream.prepareVideo(
                1280,
                720,
                2500000,
                30,
                rotation = 90
            )

            val audioReady = stream.prepareAudio(
                44100,
                true,
                128000
            )

            if (!videoReady || !audioReady) {
                statusText.text = "STREAM PREPARATION FAILED"
                showMessage(
                    "Portrait camera or microphone preparation failed"
                )
                return
            }

            // IMPORTANT:
            // Fill mode makes the preview cover the available screen.
            // It crops edges when required instead of stretching the image.

            stream.getGlInterface().setAspectRatioMode(
                AspectRatioMode.Fill
            )

            // IMPORTANT:
            // Wait for TextureView surface and its actual dimensions.
            // RootEncoder automatically starts preview when surface is ready.

            stream.startPreview(previewView, true)

            streamingPrepared = true
            statusText.text = "PORTRAIT CAMERA READY"

        } catch (e: Exception) {
            statusText.text = "CAMERA SETUP ERROR"
            showMessage("Setup error: ${e.message}")
        }
    }

    private fun setLiveButtonColor(color: Int) {
        liveButton.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    // START LIVE

    private fun startLiveStreaming() {

        val address = rtmpAddress
        val key = streamKey

        if (address.isNullOrBlank() || key.isNullOrBlank()) {
            showMessage("First create a YouTube Live Event")
            return
        }

        if (!streamingPrepared || rtmpStream == null) {
            showMessage("Camera is not ready. Please wait.")
            return
        }

        if (!hasPermissions()) {
            showMessage("Camera and microphone permissions required")
            return
        }

        try {
            val endpoint =
                address.trimEnd('/') + "/" + key

            isConnecting = true
            liveButton.text = "..."
            liveButton.isEnabled = false
            statusText.text = "STARTING LIVE..."

            rtmpStream?.startStream(endpoint)

        } catch (e: Exception) {
            isConnecting = false
            liveButton.text = "LIVE"
            liveButton.isEnabled = true
            setLiveButtonColor(Color.RED)
            statusText.text = "START LIVE FAILED"
            showMessage("Streaming error: ${e.message}")
        }
    }

    // STOP LIVE

    private fun stopLiveStreaming() {
        try {
            statusText.text = "STOPPING LIVE..."
            liveButton.isEnabled = false
            rtmpStream?.stopStream()
        } catch (e: Exception) {
            showMessage("Stop error: ${e.message}")
        }
    }

    // GOOGLE AUTHENTICATION

    private fun connectYouTube() {

        youtubeStatus.text = "Connecting to Google..."
        youtubeButton.text = "CONNECTING..."
        youtubeButton.isEnabled = false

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
                        youtubeStatus.text = "Authorization unavailable"
                        youtubeButton.text = "YOUTUBE"
                        youtubeButton.isEnabled = true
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
                youtubeButton.text = "YOUTUBE"
                youtubeButton.isEnabled = true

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
            youtubeButton.text = "YOUTUBE"
            youtubeButton.isEnabled = true
            showMessage("Google did not return an access token")
            return
        }

        youtubeAccessToken = token
        youtubeButton.text = "CHECKING..."
        youtubeButton.isEnabled = false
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

                            youtubeButton.text = "CREATE LIVE EVENT"
                            youtubeButton.isEnabled = true

                            showMessage(
                                "YouTube connected successfully!"
                            )
                        }

                    } else {
                        runOnUiThread {
                            youtubeStatus.text =
                                "No YouTube channel found"
                            youtubeButton.text = "YOUTUBE"
                            youtubeButton.isEnabled = true
                        }
                    }

                } else {
                    runOnUiThread {
                        youtubeStatus.text =
                            "YouTube API error: $responseCode"
                        youtubeButton.text = "YOUTUBE"
                        youtubeButton.isEnabled = true
                        showMessage(response)
                    }
                }

            } catch (e: Exception) {
                runOnUiThread {
                    youtubeStatus.text = "Connection error"
                    youtubeButton.text = "YOUTUBE"
                    youtubeButton.isEnabled = true
                    showMessage(e.message ?: "Unknown error")
                }

            } finally {
                connection?.disconnect()
            }

        }.start()
    }

    // CREATE LIVE EVENT DIALOG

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
                        titleInput.error = "Maximum 100 characters"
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

        youtubeStatus.text = "Creating YouTube Live Event..."
        youtubeButton.isEnabled = false
        youtubeButton.text = "CREATING..."

        Thread {

            try {

                val broadcastBody = JSONObject().apply {

                    put("snippet", JSONObject().apply {
                        put("title", title)
                        put("description", description)
                        put(
                            "scheduledStartTime",
                            Instant.now().plusSeconds(600).toString()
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

                val bindUrl =
                    "https://www.googleapis.com/youtube/v3/liveBroadcasts/bind" +
                    "?id=${encode(broadcastId)}" +
                    "&streamId=${encode(streamId)}" +
                    "&part=id,snippet,contentDetails"

                apiPost(bindUrl, token, null)

                rtmpAddress = address
                streamKey = key

                runOnUiThread {

                    youtubeStatus.text =
                        "Live Event Created Successfully"

                    youtubeButton.text = "CREATE LIVE EVENT"
                    youtubeButton.isEnabled = true

                    liveButton.isEnabled = streamingPrepared
                    liveButton.text = "LIVE"
                    setLiveButtonColor(Color.RED)

                    showMessage(
                        "YouTube Live Event created. Press LIVE to send video."
                    )
                }

            } catch (e: Exception) {

                runOnUiThread {
                    youtubeStatus.text =
                        "Live Event Creation Failed"

                    youtubeButton.text = "CREATE LIVE EVENT"
                    youtubeButton.isEnabled = true

                    showMessage(
                        "YouTube Error: ${e.message}"
                    )
                }
            }

        }.start()
    }

    // API POST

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

    private fun focusAt(x: Float, y: Float) {

        val activeCamera = cameraSource?.camera

        if (activeCamera == null) {
            statusText.text = "CAMERA NOT READY"
            return
        }

        if (previewView.width <= 0 || previewView.height <= 0) {
            return
        }

        camera = activeCamera

        val factory = SurfaceOrientedMeteringPointFactory(
            previewView.width.toFloat(),
            previewView.height.toFloat()
        )

        val point = factory.createPoint(x, y)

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

    // GENERAL

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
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
            setupStreaming()
        } else {
            showMessage(
                "Camera and Microphone permissions required"
            )
        }
    }

    override fun onDestroy() {
        try {
            rtmpStream?.stopStream()
            rtmpStream?.release()
        } catch (_: Exception) {
        }

        rtmpStream = null
        cameraSource = null
        camera = null

        super.onDestroy()
    }

    // FOCUS CIRCLE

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
