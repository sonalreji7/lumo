package dev.sr.lumo.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import dev.sr.lumo.camera.CameraController
import dev.sr.lumo.camera.FaceAligner
import dev.sr.lumo.ml.FaceDetectorGate
import dev.sr.lumo.ml.FaceDetectorGate.DropReason
import dev.sr.lumo.ml.FaceDetectorGate.GateEvaluation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BotUiState(
    val alignedFace: Bitmap? = null,
    val latencyMs: Long = 0L,
    val faceWidthRatio: Float = 0f,
    val headYawDegrees: Float = 0f,
    val statusLabel: String = "Scanning",
    val isFaceDetected: Boolean = false,
    val cameraError: String? = null
)

class BotViewModel(application: Application) : AndroidViewModel(application) {

    private val cameraController = CameraController(application.applicationContext)
    private val faceDetectorGate = FaceDetectorGate()
    private val faceAligner = FaceAligner()

    private val _uiState = MutableStateFlow(BotUiState())
    val uiState: StateFlow<BotUiState> = _uiState.asStateFlow()

    fun startCamera(lifecycleOwner: LifecycleOwner) {
        _uiState.update { it.copy(cameraError = null) }
        cameraController.start(
            lifecycleOwner = lifecycleOwner,
            onFrame = ::processFrame,
            onError = { throwable ->
                _uiState.update {
                    it.copy(
                        cameraError = throwable.localizedMessage ?: "Failed to start camera",
                        statusLabel = "Camera error"
                    )
                }
            }
        )
    }

    fun stopCamera() {
        cameraController.stop()
    }

    private fun processFrame(imageProxy: ImageProxy) {
        val startNs = SystemClock.elapsedRealtimeNanos()
        faceDetectorGate.detect(imageProxy, cameraController.executor) { evaluation ->
            imageProxy.use { proxy ->
                when (evaluation) {
                    is GateEvaluation.Accepted -> {
                        val aligned = faceAligner.align(proxy, evaluation.face)
                        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L
                        _uiState.update {
                            if (aligned != null) {
                                it.copy(
                                    alignedFace = aligned,
                                    latencyMs = elapsedMs,
                                    faceWidthRatio = evaluation.faceWidthRatio,
                                    headYawDegrees = evaluation.headYawDegrees,
                                    statusLabel = "Aligned",
                                    isFaceDetected = true
                                )
                            } else {
                                it.copy(
                                    alignedFace = null,
                                    latencyMs = elapsedMs,
                                    faceWidthRatio = evaluation.faceWidthRatio,
                                    headYawDegrees = evaluation.headYawDegrees,
                                    statusLabel = "Missing landmarks",
                                    isFaceDetected = false
                                )
                            }
                        }
                    }

                    is GateEvaluation.Dropped -> {
                        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L
                        val label = when (evaluation.reason) {
                            DropReason.YAW_TOO_LARGE -> "Dropped: Yaw > 22°"
                            DropReason.FACE_TOO_SMALL -> "Dropped: Width < 0.18"
                        }
                        _uiState.update {
                            it.copy(
                                alignedFace = null,
                                latencyMs = elapsedMs,
                                faceWidthRatio = evaluation.faceWidthRatio,
                                headYawDegrees = evaluation.headYawDegrees,
                                statusLabel = label,
                                isFaceDetected = false
                            )
                        }
                    }

                    GateEvaluation.NoFace -> {
                        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNs) / 1_000_000L
                        _uiState.update {
                            it.copy(
                                alignedFace = null,
                                latencyMs = elapsedMs,
                                faceWidthRatio = 0f,
                                headYawDegrees = 0f,
                                statusLabel = "No face",
                                isFaceDetected = false
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onCleared() {
        cameraController.shutdown()
        faceDetectorGate.close()
    }
}
