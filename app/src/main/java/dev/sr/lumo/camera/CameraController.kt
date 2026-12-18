package dev.sr.lumo.camera

import android.content.Context
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalLensFacing
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import dev.sr.lumo.data.SettingsStore
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Manages the CameraX pipeline bound to a single [ImageAnalysis] use case
 * at 480x360 with [ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST] on a single-thread executor.
 * Supports Front, Back, and External USB camera selection with graceful fallback.
 */
class CameraController(private val context: Context) {

    val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "LumoCameraAnalysis").apply { isDaemon = true }
    }

    private var cameraProvider: ProcessCameraProvider? = null
    private var imageAnalysis: ImageAnalysis? = null
    private var currentCameraSource: String = SettingsStore.CAMERA_SOURCE_FRONT
    private var lastOnFrame: ((ImageProxy) -> Unit)? = null
    private var lastOnStatusMessage: (String?) -> Unit = {}
    private var lastOnError: (Throwable) -> Unit = {}

    fun start(
        lifecycleOwner: LifecycleOwner,
        cameraSource: String = SettingsStore.CAMERA_SOURCE_FRONT,
        onFrame: (ImageProxy) -> Unit,
        onStatusMessage: (String?) -> Unit = {},
        onError: (Throwable) -> Unit = {}
    ) {
        if (executor.isShutdown) return
        currentCameraSource = cameraSource
        lastOnFrame = onFrame
        lastOnStatusMessage = onStatusMessage
        lastOnError = onError

        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener(
            {
                if (executor.isShutdown) return@addListener
                try {
                    val provider = cameraProviderFuture.get()
                    cameraProvider = provider
                    bindCamera(
                        lifecycleOwner = lifecycleOwner,
                        provider = provider,
                        cameraSource = currentCameraSource,
                        onFrame = onFrame,
                        onStatusMessage = onStatusMessage,
                        onError = onError
                    )
                } catch (t: Throwable) {
                    onError(t)
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    fun rebind(lifecycleOwner: LifecycleOwner, cameraSource: String) {
        if (executor.isShutdown) return
        currentCameraSource = cameraSource
        val onFrame = lastOnFrame ?: return
        val provider = cameraProvider
        if (provider == null) {
            start(
                lifecycleOwner = lifecycleOwner,
                cameraSource = cameraSource,
                onFrame = onFrame,
                onStatusMessage = lastOnStatusMessage,
                onError = lastOnError
            )
            return
        }
        ContextCompat.getMainExecutor(context).execute {
            if (executor.isShutdown) return@execute
            bindCamera(
                lifecycleOwner = lifecycleOwner,
                provider = provider,
                cameraSource = cameraSource,
                onFrame = onFrame,
                onStatusMessage = lastOnStatusMessage,
                onError = lastOnError
            )
        }
    }

    private fun bindCamera(
        lifecycleOwner: LifecycleOwner,
        provider: ProcessCameraProvider,
        cameraSource: String,
        onFrame: (ImageProxy) -> Unit,
        onStatusMessage: (String?) -> Unit,
        onError: (Throwable) -> Unit
    ) {
        try {
            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(
                    ResolutionStrategy(
                        TARGET_RESOLUTION,
                        ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                    )
                )
                .build()

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .apply {
                    setAnalyzer(executor) { imageProxy ->
                        onFrame(imageProxy)
                    }
                }

            val (selector, statusMessage) = resolveCameraSelector(provider, cameraSource)
            onStatusMessage(statusMessage)

            imageAnalysis?.clearAnalyzer()
            imageAnalysis = analysis
            provider.unbindAll()
            provider.bindToLifecycle(
                lifecycleOwner,
                selector,
                analysis
            )
        } catch (t: Throwable) {
            onError(t)
        }
    }

    @OptIn(ExperimentalLensFacing::class)
    private fun resolveCameraSelector(
        provider: ProcessCameraProvider,
        cameraSource: String
    ): Pair<CameraSelector, String?> {
        return when (cameraSource) {
            SettingsStore.CAMERA_SOURCE_BACK -> {
                if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) {
                    CameraSelector.DEFAULT_BACK_CAMERA to null
                } else {
                    fallbackSelector(provider, "No Back camera detected — using Front")
                }
            }

            SettingsStore.CAMERA_SOURCE_EXTERNAL -> {
                val externalSelector = CameraSelector.Builder()
                    .requireLensFacing(CameraSelector.LENS_FACING_EXTERNAL)
                    .build()
                if (provider.hasCamera(externalSelector)) {
                    externalSelector to null
                } else {
                    fallbackSelector(provider, "No CameraX USB webcam detected — using Front")
                }
            }

            else -> {
                if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                    CameraSelector.DEFAULT_FRONT_CAMERA to null
                } else {
                    fallbackSelector(provider, "No Front camera detected — using fallback")
                }
            }
        }
    }

    @OptIn(ExperimentalLensFacing::class)
    private fun fallbackSelector(
        provider: ProcessCameraProvider,
        message: String
    ): Pair<CameraSelector, String?> {
        return when {
            provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                CameraSelector.DEFAULT_FRONT_CAMERA to message
            provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) ->
                CameraSelector.DEFAULT_BACK_CAMERA to message
            else -> {
                val externalSelector = CameraSelector.Builder()
                    .requireLensFacing(CameraSelector.LENS_FACING_EXTERNAL)
                    .build()
                if (provider.hasCamera(externalSelector)) {
                    externalSelector to message
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA to message
                }
            }
        }
    }

    fun stop() {
        imageAnalysis?.clearAnalyzer()
        imageAnalysis = null
        cameraProvider?.unbindAll()
    }

    fun shutdown() {
        stop()
        executor.shutdown()
    }

    private companion object {
        val TARGET_RESOLUTION = Size(480, 360)
    }
}
