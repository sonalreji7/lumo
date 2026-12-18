package dev.sr.lumo.camera

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import androidx.camera.core.ImageProxy
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceLandmark
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Converts a CameraX [ImageProxy] into an upright, front-camera-mirrored [Bitmap]
 * and warps the detected face onto canonical ArcFace 112x112 coordinates using a
 * 2-point similarity transform from ML Kit's LEFT_EYE and RIGHT_EYE landmarks.
 */
class FaceAligner {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var cachedUprightBitmap: Bitmap? = null
    private var cachedUprightCanvas: Canvas? = null
    private val uprightMatrix = Matrix()

    private val alignedBitmap: Bitmap = createBitmap(TARGET_SIZE, TARGET_SIZE)
    private val alignedCanvas: Canvas = Canvas(alignedBitmap)
    private val warpMatrix = Matrix()

    fun align(imageProxy: ImageProxy, face: Face): Bitmap? {
        val uprightMirrored = toUprightMirroredBitmap(imageProxy)
        return align(uprightMirrored, face)
    }

    fun align(uprightMirrored: Bitmap, face: Face): Bitmap? {
        val leftEye = face.getLandmark(FaceLandmark.LEFT_EYE)?.position ?: return null
        val rightEye = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position ?: return null

        // ML Kit runs directly on uprightMirrored, so landmarks are already in uprightMirrored coordinates.
        // Sort by X so smaller X always maps to (38.2946, 51.6963) and larger X maps
        // to (73.5318, 51.5014), preventing 180-degree upside-down flips.
        val srcPoints = if (leftEye.x <= rightEye.x) {
            floatArrayOf(leftEye.x, leftEye.y, rightEye.x, rightEye.y)
        } else {
            floatArrayOf(rightEye.x, rightEye.y, leftEye.x, leftEye.y)
        }

        warpMatrix.reset()
        val mapped = warpMatrix.setPolyToPoly(srcPoints, 0, ARCFACE_DST, 0, 2)
        if (!mapped) {
            return null
        }

        alignedCanvas.drawColor(Color.BLACK)
        alignedCanvas.drawBitmap(uprightMirrored, warpMatrix, paint)
        return alignedBitmap
    }

    fun extractGenderCrop96(uprightMirrored: Bitmap, faceBoundingBox: Rect): Bitmap {
        val bmpWidth = uprightMirrored.width
        val bmpHeight = uprightMirrored.height

        // ML Kit runs directly on uprightMirrored, so faceBoundingBox is already in uprightMirrored coordinates.
        val centerX = (faceBoundingBox.left + faceBoundingBox.right) / 2f
        val centerY = (faceBoundingBox.top + faceBoundingBox.bottom) / 2f
        val boxWidth = faceBoundingBox.width().toFloat()
        val boxHeight = faceBoundingBox.height().toFloat()
        val halfSide = max(boxWidth, boxHeight) * GENDER_PAD_SCALE / 2f

        val srcLeft = (centerX - halfSide).roundToInt().coerceIn(0, (bmpWidth - 1).coerceAtLeast(0))
        val srcTop = (centerY - halfSide).roundToInt().coerceIn(0, (bmpHeight - 1).coerceAtLeast(0))
        val srcRight = (centerX + halfSide).roundToInt().coerceIn((srcLeft + 1).coerceAtMost(bmpWidth), bmpWidth)
        val srcBottom = (centerY + halfSide).roundToInt().coerceIn((srcTop + 1).coerceAtMost(bmpHeight), bmpHeight)

        val cropWidth = (srcRight - srcLeft).coerceAtLeast(1).coerceAtMost(bmpWidth - srcLeft)
        val cropHeight = (srcBottom - srcTop).coerceAtLeast(1).coerceAtMost(bmpHeight - srcTop)

        val cropped = Bitmap.createBitmap(uprightMirrored, srcLeft, srcTop, cropWidth, cropHeight)
        return if (cropped.width == GENDER_CROP_SIZE && cropped.height == GENDER_CROP_SIZE) {
            cropped
        } else {
            Bitmap.createScaledBitmap(cropped, GENDER_CROP_SIZE, GENDER_CROP_SIZE, true)
        }
    }

    fun toUprightMirroredBitmap(
        imageProxy: ImageProxy,
        mirrorHorizontally: Boolean = true
    ): Bitmap {
        val rawBitmap = imageProxy.toBitmap()
        val rotation = imageProxy.imageInfo.rotationDegrees

        val uprightWidth = if (rotation == 90 || rotation == 270) rawBitmap.height else rawBitmap.width
        val uprightHeight = if (rotation == 90 || rotation == 270) rawBitmap.width else rawBitmap.height

        val existing = cachedUprightBitmap
        val uprightMirrored: Bitmap
        val canvas: Canvas
        if (existing != null && existing.width == uprightWidth && existing.height == uprightHeight) {
            uprightMirrored = existing
            canvas = cachedUprightCanvas ?: Canvas(existing).also { cachedUprightCanvas = it }
        } else {
            uprightMirrored = createBitmap(uprightWidth, uprightHeight)
            canvas = Canvas(uprightMirrored)
            cachedUprightBitmap = uprightMirrored
            cachedUprightCanvas = canvas
        }

        uprightMatrix.reset()
        uprightMatrix.postTranslate(-rawBitmap.width / 2f, -rawBitmap.height / 2f)
        uprightMatrix.postRotate(rotation.toFloat())
        if (mirrorHorizontally) {
            uprightMatrix.postScale(-1f, 1f)
        }
        uprightMatrix.postTranslate(uprightWidth / 2f, uprightHeight / 2f)

        canvas.drawBitmap(rawBitmap, uprightMatrix, null)
        return uprightMirrored
    }

    companion object {
        const val TARGET_SIZE = 112
        const val GENDER_CROP_SIZE = 96
        private const val GENDER_PAD_SCALE = 1.4f

        // Canonical ArcFace 112x112 coordinates for LEFT_EYE, RIGHT_EYE (2-point similarity transform)
        private val ARCFACE_DST = floatArrayOf(
            38.2946f, 51.6963f,
            73.5318f, 51.5014f
        )
    }
}
