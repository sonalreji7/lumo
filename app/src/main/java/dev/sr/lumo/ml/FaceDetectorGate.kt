package dev.sr.lumo.ml

import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Fast ML Kit face detection gate that selects the largest face in the frame
 * and rejects frames with excessive yaw or insufficient face width ratio.
 */
class FaceDetectorGate {

    private val options = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
        .setMinFaceSize(MIN_FACE_WIDTH_RATIO)
        .build()

    private val detector: FaceDetector = FaceDetection.getClient(options)

    @OptIn(ExperimentalGetImage::class)
    fun detect(
        imageProxy: ImageProxy,
        callbackExecutor: Executor,
        onResult: (GateEvaluation) -> Unit
    ) {
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            onResult(GateEvaluation.NoFace)
            return
        }

        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
        val uprightWidth = if (rotationDegrees == 90 || rotationDegrees == 270) {
            imageProxy.height
        } else {
            imageProxy.width
        }

        val inputImage = InputImage.fromMediaImage(mediaImage, rotationDegrees)

        try {
            detector.process(inputImage)
                .addOnSuccessListener(callbackExecutor) { faces ->
                    onResult(evaluateFaces(faces, uprightWidth))
                }
                .addOnFailureListener(callbackExecutor) {
                    onResult(GateEvaluation.NoFace)
                }
                .addOnCanceledListener(callbackExecutor) {
                    onResult(GateEvaluation.NoFace)
                }
        } catch (_: Throwable) {
            onResult(GateEvaluation.NoFace)
        }
    }

    private fun evaluateFaces(faces: List<Face>, uprightWidth: Int): GateEvaluation {
        if (faces.isEmpty() || uprightWidth <= 0) {
            return GateEvaluation.NoFace
        }

        val largestFace = faces.maxByOrNull { face ->
            face.boundingBox.width().toLong() * face.boundingBox.height().toLong()
        } ?: return GateEvaluation.NoFace

        val faceWidthRatio = largestFace.boundingBox.width().toFloat() / uprightWidth.toFloat()
        val headYawDegrees = largestFace.headEulerAngleY

        return when {
            abs(headYawDegrees) > MAX_YAW_DEGREES -> GateEvaluation.Dropped(
                faceWidthRatio = faceWidthRatio,
                headYawDegrees = headYawDegrees,
                reason = DropReason.YAW_TOO_LARGE
            )

            faceWidthRatio < MIN_FACE_WIDTH_RATIO -> GateEvaluation.Dropped(
                faceWidthRatio = faceWidthRatio,
                headYawDegrees = headYawDegrees,
                reason = DropReason.FACE_TOO_SMALL
            )

            else -> GateEvaluation.Accepted(
                face = largestFace,
                faceWidthRatio = faceWidthRatio,
                headYawDegrees = headYawDegrees
            )
        }
    }

    fun close() {
        detector.close()
    }

    sealed interface GateEvaluation {
        data object NoFace : GateEvaluation

        data class Dropped(
            val faceWidthRatio: Float,
            val headYawDegrees: Float,
            val reason: DropReason
        ) : GateEvaluation

        data class Accepted(
            val face: Face,
            val faceWidthRatio: Float,
            val headYawDegrees: Float
        ) : GateEvaluation
    }

    enum class DropReason {
        YAW_TOO_LARGE,
        FACE_TOO_SMALL
    }

    companion object {
        const val MAX_YAW_DEGREES = 22f
        const val MIN_FACE_WIDTH_RATIO = 0.18f
    }
}
