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

        val sortedFaces = faces.sortedByDescending { face ->
            face.boundingBox.width().toLong() * face.boundingBox.height().toLong()
        }

        val validCandidates = sortedFaces.mapNotNull { face ->
            val faceWidthRatio = face.boundingBox.width().toFloat() / uprightWidth.toFloat()
            val headYawDegrees = face.headEulerAngleY
            if (abs(headYawDegrees) <= MAX_YAW_DEGREES && faceWidthRatio >= minFaceWidthRatio) {
                DetectedFaceCandidate(
                    face = face,
                    faceWidthRatio = faceWidthRatio,
                    headYawDegrees = headYawDegrees,
                    trackingId = face.trackingId
                )
            } else {
                null
            }
        }.take(MAX_CANDIDATE_FACES)

        if (validCandidates.isNotEmpty()) {
            return GateEvaluation.Accepted(candidates = validCandidates)
        }

        val largestFace = sortedFaces.first()
        val faceWidthRatio = largestFace.boundingBox.width().toFloat() / uprightWidth.toFloat()
        val headYawDegrees = largestFace.headEulerAngleY
        val reason = if (abs(headYawDegrees) > MAX_YAW_DEGREES) {
            DropReason.YAW_TOO_LARGE
        } else {
            DropReason.FACE_TOO_SMALL
        }
        return GateEvaluation.Dropped(
            faceWidthRatio = faceWidthRatio,
            headYawDegrees = headYawDegrees,
            reason = reason
        )
    }

    fun close() {
        detector.close()
    }

    data class DetectedFaceCandidate(
        val face: Face,
        val faceWidthRatio: Float,
        val headYawDegrees: Float,
        val trackingId: Int?
    )

    sealed interface GateEvaluation {
        data object NoFace : GateEvaluation

        data class Dropped(
            val faceWidthRatio: Float,
            val headYawDegrees: Float,
            val reason: DropReason
        ) : GateEvaluation

        data class Accepted(
            val candidates: List<DetectedFaceCandidate>
        ) : GateEvaluation {
            val face: Face get() = candidates.first().face
            val faceWidthRatio: Float get() = candidates.first().faceWidthRatio
            val headYawDegrees: Float get() = candidates.first().headYawDegrees
            val trackingId: Int? get() = candidates.first().trackingId
        }
    }

    enum class DropReason {
        YAW_TOO_LARGE,
        FACE_TOO_SMALL
    }

    companion object {
        const val MAX_YAW_DEGREES = 30f
        const val MIN_FACE_WIDTH_RATIO = 0.12f
        private const val DETECTOR_MIN_FACE_SIZE = 0.08f
        private const val MAX_CANDIDATE_FACES = 2
    }
}
