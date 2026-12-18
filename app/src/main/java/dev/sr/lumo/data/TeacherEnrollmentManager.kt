package dev.sr.lumo.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.core.graphics.createBitmap
import dev.sr.lumo.audio.InstantAudioPlayer
import dev.sr.lumo.camera.FaceAligner
import dev.sr.lumo.ml.FaceDetectorGate
import dev.sr.lumo.ml.MobileFaceNetEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

data class EnrollmentDraft(
    val embeddings: List<List<Float>>,
    val thumbnailBitmap: Bitmap?,
    val acceptedPhotoCount: Int,
    val rejectedPhotoCount: Int,
    val hasWrongPersonWarning: Boolean,
    val minSimilarityToFirst: Float?
)

/**
 * Processes gallery photos or live camera snapshots into face embeddings using a dedicated
 * CPU XNNPACK [MobileFaceNetEngine] so enrollment never conflicts with the camera GPU delegate.
 */
class TeacherEnrollmentManager(
    context: Context,
    private val teacherRepository: TeacherRepository,
    private val audioPlayer: InstantAudioPlayer
) {

    private val appContext = context.applicationContext
    private val faceDetectorGate = FaceDetectorGate()
    private val faceAligner = FaceAligner()
    private val cpuEngineMutex = Mutex()
    private var cpuFaceNetEngine: MobileFaceNetEngine? = null

    private fun getOrCreateCpuEngine(): MobileFaceNetEngine {
        return cpuFaceNetEngine ?: MobileFaceNetEngine(appContext, useGpu = false).also {
            cpuFaceNetEngine = it
        }
    }

    suspend fun processPhotos(uris: List<Uri>): EnrollmentDraft = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) {
            return@withContext EnrollmentDraft(
                embeddings = emptyList(),
                thumbnailBitmap = null,
                acceptedPhotoCount = 0,
                rejectedPhotoCount = 0,
                hasWrongPersonWarning = false,
                minSimilarityToFirst = null
            )
        }

        val acceptedEmbeddings = mutableListOf<FloatArray>()
        var firstAlignedCopy: Bitmap? = null
        var rejectedCount = 0

        cpuEngineMutex.withLock {
            val engine = getOrCreateCpuEngine()
            for (uri in uris) {
                val decoded = decodeBitmapWithExif(uri)
                if (decoded == null) {
                    rejectedCount++
                    continue
                }
                val face = faceDetectorGate.detectLargestFace(decoded)
                if (face == null || face.boundingBox.width() < MIN_ENROLL_FACE_WIDTH_PX) {
                    rejectedCount++
                    continue
                }
                val aligned = faceAligner.align(decoded, face)
                if (aligned == null) {
                    rejectedCount++
                    continue
                }
                val alignedCopy = aligned.copy(Bitmap.Config.ARGB_8888, false)
                if (firstAlignedCopy == null) {
                    firstAlignedCopy = alignedCopy
                }
                acceptedEmbeddings.add(engine.getEmbedding(alignedCopy))
            }

            // Single-photo augmentation: add horizontal flip + +/-15% brightness variants.
            if (uris.size == 1 && acceptedEmbeddings.size == 1 && firstAlignedCopy != null) {
                val base = firstAlignedCopy
                val flipped = flipHorizontal(base)
                val brighter = adjustBrightness(base, 1.15f)
                val darker = adjustBrightness(base, 0.85f)
                acceptedEmbeddings.add(engine.getEmbedding(flipped))
                acceptedEmbeddings.add(engine.getEmbedding(brighter))
                acceptedEmbeddings.add(engine.getEmbedding(darker))
            }
        }

        var hasWarning = false
        var minSimilarity: Float? = null
        if (acceptedEmbeddings.size >= 2 && uris.size >= 2) {
            val anchor = acceptedEmbeddings.first()
            var minSim = Float.POSITIVE_INFINITY
            for (i in 1 until acceptedEmbeddings.size) {
                val sim = dotProduct(anchor, acceptedEmbeddings[i])
                if (sim < minSim) minSim = sim
            }
            if (minSim != Float.POSITIVE_INFINITY) {
                minSimilarity = minSim
                hasWarning = minSim < WRONG_PERSON_SIMILARITY_CUTOFF
            }
        }

        EnrollmentDraft(
            embeddings = acceptedEmbeddings.map { it.toList() },
            thumbnailBitmap = firstAlignedCopy,
            acceptedPhotoCount = if (uris.size == 1 && acceptedEmbeddings.isNotEmpty()) 1 else acceptedEmbeddings.size,
            rejectedPhotoCount = rejectedCount,
            hasWrongPersonWarning = hasWarning,
            minSimilarityToFirst = minSimilarity
        )
    }

    suspend fun processLiveBitmap(bitmap: Bitmap): EnrollmentDraft = withContext(Dispatchers.IO) {
        cpuEngineMutex.withLock {
            val face = faceDetectorGate.detectLargestFace(bitmap)
            if (face == null || face.boundingBox.width() < MIN_ENROLL_FACE_WIDTH_PX) {
                return@withLock EnrollmentDraft(
                    embeddings = emptyList(),
                    thumbnailBitmap = null,
                    acceptedPhotoCount = 0,
                    rejectedPhotoCount = 1,
                    hasWrongPersonWarning = false,
                    minSimilarityToFirst = null
                )
            }
            val aligned = faceAligner.align(bitmap, face)
                ?: return@withLock EnrollmentDraft(
                    embeddings = emptyList(),
                    thumbnailBitmap = null,
                    acceptedPhotoCount = 0,
                    rejectedPhotoCount = 1,
                    hasWrongPersonWarning = false,
                    minSimilarityToFirst = null
                )
            val alignedCopy = aligned.copy(Bitmap.Config.ARGB_8888, false)
            val embedding = getOrCreateCpuEngine().getEmbedding(alignedCopy).toList()
            EnrollmentDraft(
                embeddings = listOf(embedding),
                thumbnailBitmap = alignedCopy,
                acceptedPhotoCount = 1,
                rejectedPhotoCount = 0,
                hasWrongPersonWarning = false,
                minSimilarityToFirst = null
            )
        }
    }

    suspend fun saveTeacher(
        existingTeacher: TeacherProfile?,
        displayName: String,
        spokenName: String,
        newEmbeddings: List<List<Float>>,
        thumbnailBitmap: Bitmap?
    ): TeacherProfile = withContext(Dispatchers.IO) {
        val cleanDisplay = displayName.trim()
        val cleanSpoken = spokenName.trim().ifEmpty { cleanDisplay }
        val teacherId = existingTeacher?.id ?: generateUniqueId(cleanDisplay)
        val mergedEmbeddings = (existingTeacher?.embeddings.orEmpty() + newEmbeddings)
        val profile = TeacherProfile(
            id = teacherId,
            displayName = cleanDisplay,
            spokenName = cleanSpoken,
            thumbnailPath = existingTeacher?.thumbnailPath.orEmpty(),
            embeddings = mergedEmbeddings
        )
        val saved = teacherRepository.saveTeacher(profile, thumbnailBitmap)
        audioPlayer.bakeAndLoadTeacher(saved.id, saved.spokenName)
        saved
    }

    suspend fun boostTeacherWithLiveBitmap(
        teacher: TeacherProfile,
        liveBitmap: Bitmap
    ): Boolean = withContext(Dispatchers.IO) {
        val draft = processLiveBitmap(liveBitmap)
        if (draft.embeddings.isEmpty()) return@withContext false
        val updated = teacher.copy(embeddings = teacher.embeddings + draft.embeddings)
        teacherRepository.saveTeacher(
            profile = updated,
            thumbnailBitmap = if (teacher.thumbnailPath.isBlank()) draft.thumbnailBitmap else null
        )
        true
    }

    fun deleteTeacher(teacherId: String) {
        teacherRepository.deleteTeacher(teacherId)
        audioPlayer.removeTeacherAudio(teacherId)
    }

    fun close() {
        faceDetectorGate.close()
        cpuFaceNetEngine?.close()
        cpuFaceNetEngine = null
    }

    private fun generateUniqueId(displayName: String): String {
        val base = displayName
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifEmpty { "teacher" }
        val existingIds = teacherRepository.teachers.value.mapTo(HashSet()) { it.id }
        if (base !in existingIds) return base
        var suffix = 2
        while ("${base}_$suffix" in existingIds) {
            suffix++
        }
        return "${base}_$suffix"
    }

    private fun decodeBitmapWithExif(uri: Uri): Bitmap? {
        return try {
            val source = ImageDecoder.createSource(appContext.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val maxDim = maxOf(info.size.width, info.size.height)
                if (maxDim > MAX_DECODE_DIM) {
                    val scale = MAX_DECODE_DIM.toFloat() / maxDim.toFloat()
                    decoder.setTargetSize(
                        (info.size.width * scale).toInt().coerceAtLeast(1),
                        (info.size.height * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun flipHorizontal(source: Bitmap): Bitmap {
        val out = createBitmap(source.width, source.height)
        val matrix = Matrix().apply {
            postScale(-1f, 1f, source.width / 2f, source.height / 2f)
        }
        Canvas(out).drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun adjustBrightness(source: Bitmap, factor: Float): Bitmap {
        val out = createBitmap(source.width, source.height)
        val colorMatrix = ColorMatrix().apply {
            setScale(factor, factor, factor, 1f)
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(colorMatrix)
        }
        Canvas(out).drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun dotProduct(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) {
            sum += a[i] * b[i]
        }
        return sum
    }

    companion object {
        private const val MIN_ENROLL_FACE_WIDTH_PX = 80
        private const val WRONG_PERSON_SIMILARITY_CUTOFF = 0.30f
        private const val MAX_DECODE_DIM = 1280
    }
}
