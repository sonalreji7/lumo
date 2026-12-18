package dev.sr.lumo.ui

import android.app.Application
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import dev.sr.lumo.camera.CameraController
import dev.sr.lumo.camera.FaceAligner
import dev.sr.lumo.data.TeacherProfile
import dev.sr.lumo.ml.FaceDetectorGate
import dev.sr.lumo.ml.FaceDetectorGate.DropReason
import dev.sr.lumo.ml.FaceDetectorGate.GateEvaluation
import dev.sr.lumo.ml.GenderEngine
import dev.sr.lumo.ml.GenderResult
import dev.sr.lumo.ml.MobileFaceNetEngine
import dev.sr.lumo.ml.VectorMatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicReference

data class BotUiState(
    val alignedFace: Bitmap? = null,
    val mlKitMs: Long = 0L,
    val faceNetMs: Long = 0L,
    val genderMs: Long = 0L,
    val totalMs: Long = 0L,
    val faceWidthRatio: Float = 0f,
    val headYawDegrees: Float = 0f,
    val topMatchName: String? = null,
    val matchScore: Float = 0f,
    val matchMargin: Float = 0f,
    val gender: String? = null,
    val genderConfidence: Float = 0f,
    val age: Int = 0,
    val enrolledCount: Int = 0,
    val hasLiveEmbedding: Boolean = false,
    val statusLabel: String = "Scanning",
    val isFaceDetected: Boolean = false,
    val cameraError: String? = null
)

class BotViewModel(application: Application) : AndroidViewModel(application) {

    private val cameraController = CameraController(application.applicationContext)
    private val faceDetectorGate = FaceDetectorGate()
    private val faceAligner = FaceAligner()
    private val vectorMatcher = VectorMatcher()

    private var mobileFaceNetEngine: MobileFaceNetEngine? = null
    private var genderEngine: GenderEngine? = null

    private val engineLock = Any()
    @Volatile
    private var isReleased = false

    private val latestEmbeddingRef = AtomicReference<FloatArray?>(null)
    private val enrolledTeachersRef = AtomicReference<List<TeacherProfile>>(emptyList())
    @Volatile
    private var lastPreviewUpdateMs = 0L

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

    fun snapTestMe() {
        val embedding = latestEmbeddingRef.get() ?: return
        val embeddingList = embedding.toList()
        val updated = enrolledTeachersRef.updateAndGet { current ->
            val existing = current.firstOrNull { it.id == TEST_USER_ID }
            if (existing == null) {
                current + TeacherProfile(
                    id = TEST_USER_ID,
                    displayName = "Test User",
                    spokenName = "Test User",
                    thumbnailPath = "",
                    embeddings = listOf(embeddingList)
                )
            } else {
                current.map { teacher ->
                    if (teacher.id == TEST_USER_ID) {
                        teacher.copy(embeddings = teacher.embeddings + listOf(embeddingList))
                    } else {
                        teacher
                    }
                }
            }
        }
        val matchResult = vectorMatcher.match(embedding, updated)
        _uiState.update {
            it.copy(
                enrolledCount = updated.size,
                topMatchName = matchResult.bestTeacher?.displayName,
                matchScore = matchResult.bestScore,
                matchMargin = matchResult.marginOverSecondBest
            )
        }
    }

    fun clearEnrolled() {
        enrolledTeachersRef.set(emptyList())
        _uiState.update {
            it.copy(
                enrolledCount = 0,
                topMatchName = null,
                matchScore = 0f,
                matchMargin = 0f
            )
        }
    }

    private fun ensureEnginesInitialized(): Pair<MobileFaceNetEngine, GenderEngine>? {
        if (isReleased) return null
        val appContext = getApplication<Application>().applicationContext
        val faceNet = mobileFaceNetEngine ?: MobileFaceNetEngine(appContext).also {
            mobileFaceNetEngine = it
        }
        val gender = genderEngine ?: GenderEngine(appContext).also {
            genderEngine = it
        }
        return faceNet to gender
    }

    private fun processFrame(imageProxy: ImageProxy) {
        val frameStartNs = SystemClock.elapsedRealtimeNanos()
        try {
            val delegateLabel = synchronized(engineLock) {
                ensureEnginesInitialized()?.first?.delegateType
            } ?: return

            val uprightMirrored = faceAligner.toUprightMirroredBitmap(imageProxy)
            val mlKitStartNs = SystemClock.elapsedRealtimeNanos()
            val evaluation = faceDetectorGate.detect(uprightMirrored)
            val mlKitMs = (SystemClock.elapsedRealtimeNanos() - mlKitStartNs) / 1_000_000L
            handleGateEvaluation(
                evaluation = evaluation,
                uprightMirrored = uprightMirrored,
                frameStartNs = frameStartNs,
                mlKitMs = mlKitMs,
                delegateLabel = delegateLabel
            )
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Frame error", e)
        } finally {
            imageProxy.close()
        }
    }

    private fun handleGateEvaluation(
        evaluation: GateEvaluation,
        uprightMirrored: Bitmap,
        frameStartNs: Long,
        mlKitMs: Long,
        delegateLabel: String
    ) {
        val frameSizeLabel = "${uprightMirrored.width}x${uprightMirrored.height}"

        when (evaluation) {
            is GateEvaluation.Accepted -> {
                val aligned112 = faceAligner.align(uprightMirrored, evaluation.face)
                if (aligned112 == null) {
                    latestEmbeddingRef.set(null)
                    val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                    _uiState.update {
                        it.copy(
                            alignedFace = null,
                            mlKitMs = mlKitMs,
                            faceNetMs = 0L,
                            genderMs = 0L,
                            totalMs = totalMs,
                            faceWidthRatio = evaluation.faceWidthRatio,
                            headYawDegrees = evaluation.headYawDegrees,
                            topMatchName = null,
                            matchScore = 0f,
                            matchMargin = 0f,
                            gender = null,
                            genderConfidence = 0f,
                            age = 0,
                            hasLiveEmbedding = false,
                            statusLabel = "Missing landmarks · $frameSizeLabel · $delegateLabel",
                            isFaceDetected = false
                        )
                    }
                    return
                }

                val genderCrop96 = faceAligner.extractGenderCrop96(
                    uprightMirrored,
                    evaluation.face.boundingBox
                )

                var embedding: FloatArray? = null
                var faceNetMs = 0L
                var genderResult: GenderResult? = null
                var genderMs = 0L

                synchronized(engineLock) {
                    val engines = ensureEnginesInitialized()
                    if (engines != null) {
                        val (faceNet, gender) = engines
                        val faceNetStartNs = SystemClock.elapsedRealtimeNanos()
                        embedding = faceNet.getEmbedding(aligned112)
                        faceNetMs = (SystemClock.elapsedRealtimeNanos() - faceNetStartNs) / 1_000_000L

                        val genderStartNs = SystemClock.elapsedRealtimeNanos()
                        genderResult = gender.classify(genderCrop96)
                        genderMs = (SystemClock.elapsedRealtimeNanos() - genderStartNs) / 1_000_000L
                    }
                }

                val validEmbedding = embedding
                val validGender = genderResult
                if (validEmbedding == null || validGender == null) {
                    return
                }

                latestEmbeddingRef.set(validEmbedding)
                val teachers = enrolledTeachersRef.get()
                val matchResult = vectorMatcher.match(validEmbedding, teachers)
                val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L

                val nowMs = SystemClock.elapsedRealtime()
                val shouldUpdatePreview =
                    (nowMs - lastPreviewUpdateMs) >= PREVIEW_THROTTLE_MS ||
                        _uiState.value.alignedFace == null
                val previewBitmap = if (shouldUpdatePreview) {
                    lastPreviewUpdateMs = nowMs
                    aligned112.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    null
                }

                val baseStatus = matchResult.bestTeacher?.displayName ?: "Aligned"
                _uiState.update {
                    it.copy(
                        alignedFace = previewBitmap ?: it.alignedFace,
                        mlKitMs = mlKitMs,
                        faceNetMs = faceNetMs,
                        genderMs = genderMs,
                        totalMs = totalMs,
                        faceWidthRatio = evaluation.faceWidthRatio,
                        headYawDegrees = evaluation.headYawDegrees,
                        topMatchName = matchResult.bestTeacher?.displayName,
                        matchScore = matchResult.bestScore,
                        matchMargin = matchResult.marginOverSecondBest,
                        gender = validGender.gender,
                        genderConfidence = validGender.confidence,
                        age = validGender.age,
                        enrolledCount = teachers.size,
                        hasLiveEmbedding = true,
                        statusLabel = "$baseStatus · $frameSizeLabel · $delegateLabel",
                        isFaceDetected = true
                    )
                }
            }

            is GateEvaluation.Dropped -> {
                latestEmbeddingRef.set(null)
                val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                val reasonLabel = when (evaluation.reason) {
                    DropReason.YAW_TOO_LARGE -> "Dropped: Yaw > 30°"
                    DropReason.FACE_TOO_SMALL -> "Dropped: Width < 0.12"
                }
                _uiState.update {
                    it.copy(
                        alignedFace = null,
                        mlKitMs = mlKitMs,
                        faceNetMs = 0L,
                        genderMs = 0L,
                        totalMs = totalMs,
                        faceWidthRatio = evaluation.faceWidthRatio,
                        headYawDegrees = evaluation.headYawDegrees,
                        topMatchName = null,
                        matchScore = 0f,
                        matchMargin = 0f,
                        gender = null,
                        genderConfidence = 0f,
                        age = 0,
                        hasLiveEmbedding = false,
                        statusLabel = "$reasonLabel · $frameSizeLabel · $delegateLabel",
                        isFaceDetected = false
                    )
                }
            }

            GateEvaluation.NoFace -> {
                latestEmbeddingRef.set(null)
                val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                _uiState.update {
                    it.copy(
                        alignedFace = null,
                        mlKitMs = mlKitMs,
                        faceNetMs = 0L,
                        genderMs = 0L,
                        totalMs = totalMs,
                        faceWidthRatio = 0f,
                        headYawDegrees = 0f,
                        topMatchName = null,
                        matchScore = 0f,
                        matchMargin = 0f,
                        gender = null,
                        genderConfidence = 0f,
                        age = 0,
                        hasLiveEmbedding = false,
                        statusLabel = "No face · $frameSizeLabel · $delegateLabel",
                        isFaceDetected = false
                    )
                }
            }
        }
    }

    override fun onCleared() {
        cameraController.shutdown()
        faceDetectorGate.close()
        synchronized(engineLock) {
            isReleased = true
            mobileFaceNetEngine?.close()
            mobileFaceNetEngine = null
            genderEngine?.close()
            genderEngine = null
        }
    }

    private companion object {
        const val LOG_TAG = "LumoPipeline"
        const val TEST_USER_ID = "test_user"
        const val PREVIEW_THROTTLE_MS = 150L
    }
}
