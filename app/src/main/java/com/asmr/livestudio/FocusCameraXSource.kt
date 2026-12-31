
package com.asmr.livestudio

import android.content.Context
import android.graphics.SurfaceTexture
import android.util.Range
import android.util.Size
import android.view.Surface
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.pedro.encoder.input.sources.video.Camera2Source
import com.pedro.encoder.input.sources.video.VideoSource
import com.pedro.encoder.input.video.Camera2ResolutionCalculator.getOptimalResolution
import com.pedro.encoder.input.video.CameraHelper
import java.util.concurrent.Executors

class FocusCameraXSource(
    private val context: Context
) : VideoSource(), LifecycleOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)

    private val cameraProviderFuture =
        ProcessCameraProvider.getInstance(context)

    private val cameraProvider =
        cameraProviderFuture.get()

    @Volatile
    var camera: Camera? = null
        private set

    private var preview = Preview.Builder().build()

    private var facing = CameraSelector.LENS_FACING_BACK

    private var surface: Surface? = null

    override fun create(
        width: Int,
        height: Int,
        fps: Int,
        rotation: Int
    ): Boolean {

        val cameraFacing =
            if (facing == CameraSelector.LENS_FACING_BACK) {
                CameraHelper.Facing.BACK
            } else {
                CameraHelper.Facing.FRONT
            }

        val optimalResolution = getOptimalResolution(
            Size(width, height),
            getCameraResolutions(cameraFacing).toTypedArray()
        )

        preview = Preview.Builder()
            .setTargetFrameRate(Range(fps, fps))
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            optimalResolution,
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
            .build()

        lifecycleRegistry.handleLifecycleEvent(
            Lifecycle.Event.ON_CREATE
        )

        return true
    }

    override fun start(surfaceTexture: SurfaceTexture) {

        val cameraFacing =
            if (facing == CameraSelector.LENS_FACING_BACK) {
                CameraHelper.Facing.BACK
            } else {
                CameraHelper.Facing.FRONT
            }

        val optimalResolution = getOptimalResolution(
            Size(width, height),
            getCameraResolutions(cameraFacing).toTypedArray()
        )

        surfaceTexture.setDefaultBufferSize(
            optimalResolution.width,
            optimalResolution.height
        )

        this.surfaceTexture = surfaceTexture

        lifecycleRegistry.handleLifecycleEvent(
            Lifecycle.Event.ON_START
        )

        cameraProviderFuture.addListener({

            try {
                val selector = CameraSelector.Builder()
                    .requireLensFacing(facing)
                    .build()

                preview.setSurfaceProvider { request ->

                    val cameraSurface = Surface(surfaceTexture)

                    request.provideSurface(
                        cameraSurface,
                        Executors.newSingleThreadExecutor()
                    ) {
                    }

                    surface = cameraSurface
                }

                camera = cameraProvider.bindToLifecycle(
                    this,
                    selector,
                    preview
                )

            } catch (e: Exception) {
                camera = null
            }

        }, ContextCompat.getMainExecutor(context))
    }

    override fun stop() {

        lifecycleRegistry.handleLifecycleEvent(
            Lifecycle.Event.ON_STOP
        )

        camera?.let {

            cameraProvider.unbindAll()

            camera = null

            surface?.release()
            surface = null
        }
    }

    override fun release() {

        lifecycleRegistry.handleLifecycleEvent(
            Lifecycle.Event.ON_DESTROY
        )
    }

    override fun isRunning(): Boolean {
        return camera != null
    }

    fun getCameraResolutions(
        facing: CameraHelper.Facing
    ): List<Size> {

        val camera2 = Camera2Source(context)

        return camera2.getCameraResolutions(facing)
    }

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry
}
