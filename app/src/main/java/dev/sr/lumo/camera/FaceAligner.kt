package dev.sr.lumo.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.camera.core.ImageProxy
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark

/**
 * Converts a CameraX [ImageProxy] into an upright, front-camera-mirrored [Bitmap]
 * and warps the detected face onto canonical ArcFace 112x112 coordinates using
 * ML Kit's LEFT_EYE, RIGHT_EYE, and NOSE_BASE landmarks.
 */
class FaceAligner {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun align(imageProxy: ImageProxy, face: Face): Bitmap? {
        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position ?: return null
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position ?: return null
        val noseBase = face.getLandmark(FaceLandmark.NOSE_BASE)?.position ?: return null

        val uprightMirrored = toUprightMirroredBitmap(imageProxy)
        val width = uprightMirrored.width.toFloat()

        // ML Kit computes landmarks on the un-mirrored upright frame; mirror X to match
        // the horizontally flipped front-camera bitmap.
        val srcPoints = floatArrayOf(
            width - leftEye.x, leftEye.y,
            width - rightEye.x, rightEye.y,
            width - noseBase.x, noseBase.y
        )

        val warpMatrix = Matrix()
        val mapped = warpMatrix.setPolyToPoly(srcPoints, 0, ARCFACE_DST, 0, 3)
        if (!mapped) {
            uprightMirrored.recycle()
            return null
        }

        val aligned = createBitmap(TARGET_SIZE, TARGET_SIZE)
        Canvas(aligned).drawBitmap(uprightMirrored, warpMatrix, paint)
        uprightMirrored.recycle()
        return aligned
    }

    fun toUprightMirroredBitmap(imageProxy: ImageProxy): Bitmap {
        val rawBitmap = imageProxy.toBitmap()
        val rotation = imageProxy.imageInfo.rotationDegrees

        val uprightWidth = if (rotation == 90 || rotation == 270) rawBitmap.height else rawBitmap.width
        val uprightHeight = if (rotation == 90 || rotation == 270) rawBitmap.width else rawBitmap.height

        val transform = Matrix().apply {
            postTranslate(-rawBitmap.width / 2f, -rawBitmap.height / 2f)
            postRotate(rotation.toFloat())
            postScale(-1f, 1f)
            postTranslate(uprightWidth / 2f, uprightHeight / 2f)
        }

        val uprightMirrored = createBitmap(uprightWidth, uprightHeight)
        Canvas(uprightMirrored).drawBitmap(rawBitmap, transform, paint)
        rawBitmap.recycle()
        return uprightMirrored
    }

    companion object {
        const val TARGET_SIZE = 112

        // Canonical ArcFace 112x112 coordinates for LEFT_EYE, RIGHT_EYE, NOSE_BASE
        private val ARCFACE_DST = floatArrayOf(
            38.2946f, 51.6963f,
            73.5318f, 51.5014f,
            56.0252f, 71.7366f
        )
    }
}
