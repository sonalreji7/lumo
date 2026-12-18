package dev.sr.lumo.ml

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlin.math.abs

/**
 * Fast ML Kit face detection gate that selects the largest face in the frame
 * and rejects frames with excessive yaw or insufficient face width ratio.
 */
class FaceDetectorGate {

    @Volatile
    var minFaceWidthRatio: Float = MIN_FACE_WIDTH_RATIO

    private val options = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
        .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
        .setMinFaceSize(DETECTOR_MIN_FACE_SIZE)
        .enableTracking()
        .build()

    private val detector: FaceDetector = FaceDetection.getClient(options)

    fun detect(uprightMirrored: Bitmap): GateEvaluation {
        val uprightWidth = uprightMirrored.width
        if (uprightWidth <= 0 || uprightMirrored.height <= 0) {
            return GateEvaluation.NoFace
        }

        val inputImage = InputImage.fromBitmap(uprightMirrored, 0)
        return try {
            val faces = Tasks.await(detector.process(inputImage))
            evaluateFaces(faces, uprightWidth)
        } catch (_: Throwable) {
            GateEvaluation.NoFace
        }
    }

    fun detectLargestFace(bitmap: Bitmap): Face? {
        if (bitmap.width <= 0 || bitmap.height <= 0) return null
        val inputImage = InputImage.fromBitmap(bitmap, 0)
        return try {
            val faces = Tasks.await(detector.process(inputImage))
            faces.maxByOrNull { face ->
                face.boundingBox.width().toLong() * face.boundingBox.height().toLong()
            }
        } catch (_: Throwable) {
            null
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

            faceWidthRatio < minFaceWidthRatio -> GateEvaluation.Dropped(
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
        const val MAX_YAW_DEGREES = 30f
        const val MIN_FACE_WIDTH_RATIO = 0.12f
        private const val DETECTOR_MIN_FACE_SIZE = 0.08f
    }
}
