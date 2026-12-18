package dev.sr.lumo.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import dev.sr.lumo.audio.InstantAudioPlayer
import dev.sr.lumo.camera.FaceAligner
import dev.sr.lumo.ml.FaceDetectorGate
import dev.sr.lumo.ml.GenderEngine
import dev.sr.lumo.ml.MobileFaceNetEngine
import dev.sr.lumo.ml.VectorMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class EnrollmentDraft(
    val embeddings: List<List<Float>>,
    val thumbnailBitmap: Bitmap?,
    val acceptedPhotoCount: Int,
    val rejectedPhotoCount: Int,
    val hasWrongPersonWarning: Boolean,
    val minSimilarityToFirst: Float?
)

@Serializable
data class BulkFacultyEntry(
    val id: String,
    val rawName: String = "",
    val firstName: String = "",
    val honorific: String = "",
    val role: String = "",
    val department: String = "",
    val imageFile: String = ""
)

data class BulkSkippedItem(
    val id: String,
    val rawName: String,
    val reason: String
)

data class BulkImportReport(
    val totalCount: Int,
    val importedCount: Int,
    val skippedCount: Int,
    val skippedItems: List<BulkSkippedItem>
)

/**
 * Processes gallery photos, live camera snapshots, or bulk faculty ZIP packages into
 * face embeddings using dedicated CPU XNNPACK engines so enrollment never conflicts
 * with the camera GPU delegate.
 */
class TeacherEnrollmentManager(
    context: Context,
    private val teacherRepository: TeacherRepository,
    private val audioPlayer: InstantAudioPlayer,
    private val vectorMatcher: VectorMatcher? = null
) {

    private val appContext = context.applicationContext
    private val faceDetectorGate = FaceDetectorGate()
    private val faceAligner = FaceAligner()
    private val cpuEngineMutex = Mutex()
    private var cpuFaceNetEngine: MobileFaceNetEngine? = null
    private var cpuGenderEngine: GenderEngine? = null
    private val bulkJson = Json { ignoreUnknownKeys = true }

    private fun getOrCreateCpuEngine(): MobileFaceNetEngine {
        return cpuFaceNetEngine ?: MobileFaceNetEngine(appContext, useGpu = false).also {
            cpuFaceNetEngine = it
        }
    }

    private fun getOrCreateCpuGenderEngine(): GenderEngine {
        return cpuGenderEngine ?: GenderEngine(appContext, useGpu = false).also {
            cpuGenderEngine = it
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

    suspend fun importBulkZip(
        zipUri: Uri,
        onProgress: (processed: Int, total: Int, imported: Int, skipped: Int) -> Unit
    ): BulkImportReport = withContext(Dispatchers.IO) {
        val tmpDir = File(appContext.cacheDir, "bulk_import_${System.currentTimeMillis()}").apply {
            mkdirs()
        }
        try {
            val inputStream = appContext.contentResolver.openInputStream(zipUri)
                ?: error("Unable to open selected ZIP file")
            val canonicalRoot = tmpDir.canonicalPath
            var facultyJsonFile: File? = null

            ZipInputStream(BufferedInputStream(inputStream)).use { zipIn ->
                var entry: ZipEntry? = zipIn.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val normalizedName = entry.name.trimStart('/')
                        val isMetadata = normalizedName == "faculty.json"
                        val isImage = normalizedName.startsWith("images/")
                        if (isMetadata || isImage) {
                            val outFile = File(tmpDir, normalizedName)
                            if (outFile.canonicalPath.startsWith(canonicalRoot)) {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { out ->
                                    zipIn.copyTo(out)
                                }
                                if (isMetadata) {
                                    facultyJsonFile = outFile
                                }
                            }
                        }
                    }
                    zipIn.closeEntry()
                    entry = zipIn.nextEntry
                }
            }

            val jsonFile = facultyJsonFile
                ?: error("ZIP is missing faculty.json")
            val entries = bulkJson.decodeFromString<List<BulkFacultyEntry>>(jsonFile.readText())
            val total = entries.size
            var processed = 0
            val importedProfiles = ArrayList<TeacherProfile>(total)
            val skippedItems = mutableListOf<BulkSkippedItem>()

            onProgress(0, total, 0, 0)

            cpuEngineMutex.withLock {
                val faceNet = getOrCreateCpuEngine()
                val genderEngine = getOrCreateCpuGenderEngine()

                for (entry in entries) {
                    val labelName = entry.rawName.ifBlank { entry.firstName }.ifBlank { entry.id }
                    val relImage = entry.imageFile.trimStart('/')
                    val imgFile = if (relImage.isNotBlank()) File(tmpDir, relImage) else null

                    if (imgFile == null || !imgFile.isFile || !imgFile.canonicalPath.startsWith(canonicalRoot)) {
                        skippedItems.add(
                            BulkSkippedItem(entry.id, labelName, "Missing image file (${entry.imageFile})")
                        )
                        processed++
                        onProgress(processed, total, importedProfiles.size, skippedItems.size)
                        continue
                    }

                    val decoded = decodeFileSafely(imgFile)
                    if (decoded == null) {
                        skippedItems.add(
                            BulkSkippedItem(entry.id, labelName, "Corrupt or unreadable image")
                        )
                        processed++
                        onProgress(processed, total, importedProfiles.size, skippedItems.size)
                        continue
                    }

                    val detectBitmap = if (decoded.width < MIN_DETECT_SIDE_PX || decoded.height < MIN_DETECT_SIDE_PX) {
                        decoded.scale(decoded.width * 2, decoded.height * 2, true)
                    } else {
                        decoded
                    }

                    try {
                        val face = faceDetectorGate.detectLargestFace(detectBitmap)
                        if (face == null) {
                            skippedItems.add(
                                BulkSkippedItem(entry.id, labelName, "No face detected")
                            )
                            continue
                        }
                        if (face.boundingBox.width() < MIN_BULK_FACE_WIDTH_PX) {
                            skippedItems.add(
                                BulkSkippedItem(
                                    entry.id,
                                    labelName,
                                    "Face too small (${face.boundingBox.width()}px < ${MIN_BULK_FACE_WIDTH_PX}px)"
                                )
                            )
                            continue
                        }

                        val aligned = faceAligner.align(detectBitmap, face)
                        if (aligned == null) {
                            skippedItems.add(
                                BulkSkippedItem(entry.id, labelName, "Missing facial landmarks for alignment")
                            )
                            continue
                        }

                        val alignedCopy = aligned.copy(Bitmap.Config.ARGB_8888, false)
                        val flipped = flipHorizontal(alignedCopy)
                        val brighter = adjustBrightness(alignedCopy, 1.15f)
                        val darker = adjustBrightness(alignedCopy, 0.85f)

                        val embeddings = listOf(
                            faceNet.getEmbedding(alignedCopy).toList(),
                            faceNet.getEmbedding(flipped).toList(),
                            faceNet.getEmbedding(brighter).toList(),
                            faceNet.getEmbedding(darker).toList()
                        )

                        flipped.recycle()
                        brighter.recycle()
                        darker.recycle()

                        val resolvedHonorific = when {
                            entry.honorific.equals("Sir", ignoreCase = true) -> "Sir"
                            entry.honorific.equals("Ma'am", ignoreCase = true) -> "Ma'am"
                            entry.honorific.equals("AUTO", ignoreCase = true) -> {
                                val crop96 = faceAligner.extractGenderCrop96(detectBitmap, face.boundingBox)
                                val genderResult = genderEngine.classify(crop96)
                                if (crop96 !== detectBitmap) crop96.recycle()
                                if (genderResult.gender == "M") "Sir" else "Ma'am"
                            }
                            else -> ""
                        }

                        val baseFirst = entry.firstName.trim()
                            .ifEmpty { entry.rawName.trim() }
                            .ifEmpty { entry.id }
                        val greetingName = if (resolvedHonorific.isNotBlank()) {
                            "$baseFirst $resolvedHonorific"
                        } else {
                            baseFirst
                        }

                        val thumbPath = teacherRepository.saveThumbnail(entry.id, alignedCopy)
                        alignedCopy.recycle()

                        importedProfiles.add(
                            TeacherProfile(
                                id = entry.id,
                                displayName = greetingName,
                                spokenName = greetingName,
                                thumbnailPath = thumbPath,
                                embeddings = embeddings,
                                honorific = resolvedHonorific,
                                department = entry.department.trim()
                            )
                        )
                    } finally {
                        if (detectBitmap !== decoded) {
                            detectBitmap.recycle()
                        }
                        decoded.recycle()
                        processed++
                        onProgress(processed, total, importedProfiles.size, skippedItems.size)
                    }
                }
            }

            val allTeachers = teacherRepository.saveAll(importedProfiles)
            vectorMatcher?.updateGallery(allTeachers)
            audioPlayer.enqueueBackgroundBaking(allTeachers)

            BulkImportReport(
                totalCount = total,
                importedCount = importedProfiles.size,
                skippedCount = skippedItems.size,
                skippedItems = skippedItems
            )
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    suspend fun saveTeacher(
        existingTeacher: TeacherProfile?,
        displayName: String,
        spokenName: String,
        newEmbeddings: List<List<Float>>,
        thumbnailBitmap: Bitmap?,
        honorific: String = existingTeacher?.honorific.orEmpty(),
        department: String = existingTeacher?.department.orEmpty()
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
            embeddings = mergedEmbeddings,
            honorific = honorific,
            department = department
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
        cpuGenderEngine?.close()
        cpuGenderEngine = null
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

    private fun decodeFileSafely(file: File): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > MAX_DECODE_DIM) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (_: Throwable) {
            null
        }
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
        private const val MIN_BULK_FACE_WIDTH_PX = 48
        private const val MIN_DETECT_SIDE_PX = 240
        private const val WRONG_PERSON_SIMILARITY_CUTOFF = 0.30f
        private const val MAX_DECODE_DIM = 1280
    }
}
