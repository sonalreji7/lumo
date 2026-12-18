package dev.sr.lumo.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import dev.sr.lumo.audio.InstantAudioPlayer
import dev.sr.lumo.camera.CameraController
import dev.sr.lumo.camera.FaceAligner
import dev.sr.lumo.data.AppSettings
import dev.sr.lumo.data.BackupManager
import dev.sr.lumo.data.BulkImportReport
import dev.sr.lumo.data.EnrollmentDraft
import dev.sr.lumo.data.SettingsStore
import dev.sr.lumo.data.TeacherEnrollmentManager
import dev.sr.lumo.data.TeacherProfile
import dev.sr.lumo.data.TeacherRepository
import dev.sr.lumo.domain.GreetingDecisionEngine
import dev.sr.lumo.domain.GreetingEvent
import dev.sr.lumo.ml.FaceDetectorGate
import dev.sr.lumo.ml.FaceDetectorGate.DetectedFaceCandidate
import dev.sr.lumo.ml.FaceDetectorGate.DropReason
import dev.sr.lumo.ml.FaceDetectorGate.GateEvaluation
import dev.sr.lumo.ml.GenderEngine
import dev.sr.lumo.ml.GenderResult
import dev.sr.lumo.ml.MatchResult
import dev.sr.lumo.ml.MobileFaceNetEngine
import dev.sr.lumo.ml.VectorMatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class BulkImportProgress(
    val processed: Int,
    val total: Int,
    val imported: Int,
    val skipped: Int
)

data class BotUiState(
    val alignedFace: Bitmap? = null,
    val mlKitMs: Long = 0L,
    val faceNetMs: Long = 0L,
    val genderMs: Long = 0L,
    val totalMs: Long = 0L,
    val faceWidthRatio: Float = 0f,
    val headYawDegrees: Float = 0f,
    val faceOffsetX: Float = 0f,
    val faceOffsetY: Float = 0f,
    val topMatchName: String? = null,
    val matchScore: Float = 0f,
    val matchMargin: Float = 0f,
    val gender: String? = null,
    val genderConfidence: Float = 0f,
    val age: Int = 0,
    val enrolledCount: Int = 0,
    val greetingEvent: GreetingEvent = GreetingEvent.Idle,
    val isSpeaking: Boolean = false,
    val settings: AppSettings = AppSettings(),
    val teachers: List<TeacherProfile> = emptyList(),
    val isAdminOpen: Boolean = false,
    val isAdminBusy: Boolean = false,
    val adminStatusMessage: String? = null,
    val voiceCacheProgress: Pair<Int, Int> = 0 to 0,
    val bulkImportProgress: BulkImportProgress? = null,
    val bulkImportReport: BulkImportReport? = null,
    val statusLabel: String = "Scanning",
    val isFaceDetected: Boolean = false,
    val cameraStatusMessage: String? = null,
    val cameraError: String? = null
)

class BotViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val settingsStore = SettingsStore(appContext)
    private val teacherRepository = TeacherRepository(appContext)
    private val cameraController = CameraController(appContext)
    private val faceDetectorGate = FaceDetectorGate()
    private val faceAligner = FaceAligner()
    private val vectorMatcher = VectorMatcher()
    private val greetingDecisionEngine = GreetingDecisionEngine()
    private val _uiState = MutableStateFlow(BotUiState())
    val uiState: StateFlow<BotUiState> = _uiState.asStateFlow()

    private val audioPlayer = InstantAudioPlayer(appContext) { speaking ->
        _uiState.update { it.copy(isSpeaking = speaking) }
    }
    private val enrollmentManager = TeacherEnrollmentManager(
        context = appContext,
        teacherRepository = teacherRepository,
        audioPlayer = audioPlayer,
        vectorMatcher = vectorMatcher
    )
    private val backupManager = BackupManager(
        context = appContext,
        teacherRepository = teacherRepository,
        audioPlayer = audioPlayer
    )

    private var mobileFaceNetEngine: MobileFaceNetEngine? = null
    private var genderEngine: GenderEngine? = null

    private val engineLock = Any()
    private val decisionLock = Any()
    @Volatile
    private var isReleased = false

    private val isAdminPanelOpen = AtomicBoolean(false)
    private val pendingLiveCaptureRef = AtomicReference<CompletableDeferred<Bitmap?>?>(null)
    private val enrolledTeachersRef = AtomicReference<List<TeacherProfile>>(emptyList())
    private var lifecycleOwnerRef: WeakReference<LifecycleOwner>? = null
    @Volatile
    private var mirrorCameraEnabled = true
    @Volatile
    private var lastPreviewUpdateMs = 0L
    @Volatile
    private var greetHoldUntilMs = 0L
    private var greetHoldJob: Job? = null

    init {
        val initialSettings = settingsStore.getSettings()
        faceDetectorGate.minFaceWidthRatio = initialSettings.minFaceWidthRatio
        mirrorCameraEnabled = initialSettings.mirrorCamera
        synchronized(decisionLock) {
            greetingDecisionEngine.updateCooldowns(
                teacherMs = initialSettings.teacherCooldownSec * 1000L,
                guestMs = initialSettings.guestCooldownSec * 1000L
            )
            greetingDecisionEngine.updateMatchThreshold(initialSettings.matchThreshold)
        }
        _uiState.update { it.copy(settings = initialSettings) }

        viewModelScope.launch {
            teacherRepository.teachers.collect { list ->
                enrolledTeachersRef.set(list)
                vectorMatcher.updateGallery(list)
                _uiState.update { state ->
                    state.copy(
                        teachers = list,
                        enrolledCount = list.size
                    )
                }
            }
        }

        viewModelScope.launch {
            audioPlayer.bakingProgress.collect { progress ->
                _uiState.update { it.copy(voiceCacheProgress = progress) }
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val loaded = teacherRepository.loadAll()
            vectorMatcher.updateGallery(loaded)
            if (loaded.isNotEmpty()) {
                audioPlayer.enqueueBackgroundBaking(loaded)
            }
        }
    }

    fun startCamera(lifecycleOwner: LifecycleOwner) {
        lifecycleOwnerRef = WeakReference(lifecycleOwner)
        _uiState.update { it.copy(cameraError = null, cameraStatusMessage = null) }
        cameraController.start(
            lifecycleOwner = lifecycleOwner,
            cameraSource = _uiState.value.settings.cameraSource,
            onFrame = ::processFrame,
            onStatusMessage = { statusMsg ->
                _uiState.update { it.copy(cameraStatusMessage = statusMsg) }
            },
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

    fun setAdminPanelOpen(open: Boolean) {
        isAdminPanelOpen.set(open)
        if (open) {
            greetHoldJob?.cancel()
            greetHoldUntilMs = 0L
            synchronized(decisionLock) {
                greetingDecisionEngine.onNoFace()
            }
            _uiState.update {
                it.copy(
                    isAdminOpen = true,
                    greetingEvent = GreetingEvent.Idle,
                    isSpeaking = false,
                    faceOffsetX = 0f,
                    faceOffsetY = 0f,
                    adminStatusMessage = null
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isAdminOpen = false,
                    adminStatusMessage = null
                )
            }
        }
    }

    fun updateTeacherCooldownSec(seconds: Int) {
        val updated = settingsStore.setTeacherCooldownSec(seconds)
        synchronized(decisionLock) {
            greetingDecisionEngine.updateCooldowns(
                teacherMs = updated.teacherCooldownSec * 1000L,
                guestMs = updated.guestCooldownSec * 1000L
            )
        }
        _uiState.update { it.copy(settings = updated) }
    }

    fun updateGuestCooldownSec(seconds: Int) {
        val updated = settingsStore.setGuestCooldownSec(seconds)
        synchronized(decisionLock) {
            greetingDecisionEngine.updateCooldowns(
                teacherMs = updated.teacherCooldownSec * 1000L,
                guestMs = updated.guestCooldownSec * 1000L
            )
        }
        _uiState.update { it.copy(settings = updated) }
    }

    fun updateShowDebugHud(show: Boolean) {
        val updated = settingsStore.setShowDebugHud(show)
        _uiState.update { it.copy(settings = updated) }
    }

    fun updateMatchThreshold(threshold: Float) {
        val updated = settingsStore.setMatchThreshold(threshold)
        synchronized(decisionLock) {
            greetingDecisionEngine.updateMatchThreshold(updated.matchThreshold)
        }
        _uiState.update { it.copy(settings = updated) }
    }

    fun updateMinFaceWidthRatio(ratio: Float) {
        val updated = settingsStore.setMinFaceWidthRatio(ratio)
        faceDetectorGate.minFaceWidthRatio = updated.minFaceWidthRatio
        _uiState.update { it.copy(settings = updated) }
    }

    fun updateCameraSource(source: String) {
        val updated = settingsStore.setCameraSource(source)
        _uiState.update {
            it.copy(
                settings = updated,
                cameraStatusMessage = null,
                cameraError = null
            )
        }
        lifecycleOwnerRef?.get()?.let { owner ->
            cameraController.rebind(owner, updated.cameraSource)
        }
    }

    fun updateMirrorCamera(mirror: Boolean) {
        val updated = settingsStore.setMirrorCamera(mirror)
        mirrorCameraEnabled = updated.mirrorCamera
        _uiState.update { it.copy(settings = updated) }
    }

    fun speakVoicePreview(spokenName: String) {
        audioPlayer.speakPreview(spokenName)
    }

    suspend fun processSelectedPhotos(uris: List<Uri>): EnrollmentDraft {
        return enrollmentManager.processPhotos(uris)
    }

    suspend fun captureAndProcessLiveFrame(): EnrollmentDraft? {
        val liveBitmap = captureNextLiveFrame() ?: return null
        return enrollmentManager.processLiveBitmap(liveBitmap)
    }

    fun saveTeacher(
        existingTeacher: TeacherProfile?,
        displayName: String,
        spokenName: String,
        newEmbeddings: List<List<Float>>,
        thumbnailBitmap: Bitmap?,
        honorific: String = existingTeacher?.honorific.orEmpty(),
        onComplete: () -> Unit
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAdminBusy = true, adminStatusMessage = null) }
            val saved = enrollmentManager.saveTeacher(
                existingTeacher = existingTeacher,
                displayName = displayName,
                spokenName = spokenName,
                newEmbeddings = newEmbeddings,
                thumbnailBitmap = thumbnailBitmap,
                honorific = honorific
            )
            synchronized(decisionLock) {
                greetingDecisionEngine.resetTeacherCooldown(saved.id)
            }
            _uiState.update {
                it.copy(
                    isAdminBusy = false,
                    adminStatusMessage = "Saved ${saved.displayName} (${saved.embeddings.size} vectors)."
                )
            }
            onComplete()
        }
    }

    fun boostTeacherWithLiveFrame(teacher: TeacherProfile) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAdminBusy = true, adminStatusMessage = null) }
            val liveBitmap = captureNextLiveFrame()
            val message = if (liveBitmap == null) {
                "Live camera frame unavailable."
            } else {
                val boosted = enrollmentManager.boostTeacherWithLiveBitmap(teacher, liveBitmap)
                if (boosted) {
                    synchronized(decisionLock) {
                        greetingDecisionEngine.resetTeacherCooldown(teacher.id)
                    }
                    "Boosted ${teacher.displayName} with a live camera vector."
                } else {
                    "No clear face (>= 80px) detected in live frame."
                }
            }
            _uiState.update { it.copy(isAdminBusy = false, adminStatusMessage = message) }
        }
    }

    fun deleteTeacher(teacher: TeacherProfile) {
        viewModelScope.launch(Dispatchers.IO) {
            enrollmentManager.deleteTeacher(teacher.id)
            synchronized(decisionLock) {
                greetingDecisionEngine.resetTeacherCooldown(teacher.id)
            }
            _uiState.update {
                it.copy(adminStatusMessage = "Deleted ${teacher.displayName}.")
            }
        }
    }

    fun exportBackup(destUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAdminBusy = true, adminStatusMessage = null) }
            val result = backupManager.exportToZip(destUri)
            val msg = result.fold(
                onSuccess = { count -> "Exported $count files to backup ZIP." },
                onFailure = { err -> "Export failed: ${err.localizedMessage ?: "Unknown error"}" }
            )
            _uiState.update { it.copy(isAdminBusy = false, adminStatusMessage = msg) }
        }
    }

    fun importBackup(sourceUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isAdminBusy = true, adminStatusMessage = null) }
            val result = backupManager.importFromZip(sourceUri)
            synchronized(decisionLock) {
                greetingDecisionEngine.resetCooldowns()
            }
            val currentTeachers = teacherRepository.teachers.value
            vectorMatcher.updateGallery(currentTeachers)
            if (currentTeachers.isNotEmpty()) {
                audioPlayer.enqueueBackgroundBaking(currentTeachers)
            }
            val msg = result.fold(
                onSuccess = { count -> "Imported $count files from backup ZIP." },
                onFailure = { err -> "Import failed: ${err.localizedMessage ?: "Unknown error"}" }
            )
            _uiState.update { it.copy(isAdminBusy = false, adminStatusMessage = msg) }
        }
    }

    fun bulkImportFacultyZip(zipUri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isAdminBusy = true,
                    adminStatusMessage = null,
                    bulkImportReport = null,
                    bulkImportProgress = BulkImportProgress(0, 0, 0, 0)
                )
            }
            val outcome = runCatching {
                enrollmentManager.importBulkZip(zipUri) { processed, total, imported, skipped ->
                    _uiState.update {
                        it.copy(
                            bulkImportProgress = BulkImportProgress(
                                processed = processed,
                                total = total,
                                imported = imported,
                                skipped = skipped
                            )
                        )
                    }
                }
            }
            synchronized(decisionLock) {
                greetingDecisionEngine.resetCooldowns()
            }
            outcome.fold(
                onSuccess = { report ->
                    _uiState.update {
                        it.copy(
                            isAdminBusy = false,
                            bulkImportProgress = null,
                            bulkImportReport = report,
                            adminStatusMessage = "Bulk import complete: ${report.importedCount} imported, ${report.skippedCount} skipped."
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isAdminBusy = false,
                            bulkImportProgress = null,
                            adminStatusMessage = "Bulk import failed: ${err.localizedMessage ?: "Unknown error"}"
                        )
                    }
                }
            )
        }
    }

    fun dismissBulkImportReport() {
        _uiState.update { it.copy(bulkImportReport = null) }
    }

    fun clearAdminStatus() {
        _uiState.update { it.copy(adminStatusMessage = null) }
    }

    private suspend fun captureNextLiveFrame(): Bitmap? {
        val deferred = CompletableDeferred<Bitmap?>()
        pendingLiveCaptureRef.getAndSet(deferred)?.complete(null)
        return withTimeoutOrNull(LIVE_CAPTURE_TIMEOUT_MS) { deferred.await() }
    }

    private fun ensureEnginesInitialized(): Pair<MobileFaceNetEngine, GenderEngine>? {
        if (isReleased) return null
        val faceNet = mobileFaceNetEngine ?: MobileFaceNetEngine(appContext, useGpu = true).also {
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

            val uprightMirrored = faceAligner.toUprightMirroredBitmap(
                imageProxy = imageProxy,
                mirrorHorizontally = mirrorCameraEnabled
            )
            pendingLiveCaptureRef.getAndSet(null)?.complete(
                uprightMirrored.copy(Bitmap.Config.ARGB_8888, false)
            )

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
        val adminPaused = isAdminPanelOpen.get()

        when (evaluation) {
            is GateEvaluation.Accepted -> {
                val candidates = evaluation.candidates
                val primaryCandidate = candidates.first()

                if (adminPaused) {
                    val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                    _uiState.update {
                        it.copy(
                            mlKitMs = mlKitMs,
                            totalMs = totalMs,
                            faceWidthRatio = primaryCandidate.faceWidthRatio,
                            headYawDegrees = primaryCandidate.headYawDegrees,
                            faceOffsetX = 0f,
                            faceOffsetY = 0f,
                            greetingEvent = GreetingEvent.Idle,
                            isSpeaking = false,
                            statusLabel = "Admin paused · $frameSizeLabel · $delegateLabel",
                            isFaceDetected = true
                        )
                    }
                    return
                }

                val teachers = enrolledTeachersRef.get()
                val skipGenderThreshold =
                    (_uiState.value.settings.matchThreshold - 0.13f).coerceAtLeast(0.30f)

                var chosenCandidate: DetectedFaceCandidate? = null
                var chosenAligned: Bitmap? = null
                var chosenEmbedding: FloatArray? = null
                var chosenMatch: MatchResult? = null
                var chosenFaceNetMs = 0L

                var fallbackCandidate: DetectedFaceCandidate? = null
                var fallbackAligned: Bitmap? = null
                var fallbackEmbedding: FloatArray? = null
                var fallbackMatch: MatchResult? = null
                var fallbackFaceNetMs = 0L

                for (index in candidates.indices) {
                    val cand = candidates[index]
                    val aligned = faceAligner.align(uprightMirrored, cand.face) ?: continue

                    var embedding: FloatArray? = null
                    var fnMs = 0L
                    synchronized(engineLock) {
                        val faceNet = ensureEnginesInitialized()?.first
                        if (faceNet != null) {
                            val faceNetStartNs = SystemClock.elapsedRealtimeNanos()
                            embedding = faceNet.getEmbedding(aligned)
                            fnMs = (SystemClock.elapsedRealtimeNanos() - faceNetStartNs) / 1_000_000L
                        }
                    }

                    val validEmbedding = embedding ?: continue
                    val match = vectorMatcher.match(validEmbedding, teachers)

                    if (fallbackCandidate == null) {
                        fallbackCandidate = cand
                        fallbackAligned = aligned
                        fallbackEmbedding = validEmbedding
                        fallbackMatch = match
                        fallbackFaceNetMs = fnMs
                    }

                    val hasNextCandidate = index < candidates.lastIndex
                    if (hasNextCandidate) {
                        val matchedTeacher = match.bestTeacher
                        val isTeacherCandidate =
                            matchedTeacher != null && match.bestScore >= skipGenderThreshold
                        val onCooldown = synchronized(decisionLock) {
                            if (isTeacherCandidate) {
                                greetingDecisionEngine.isTeacherOnCooldown(matchedTeacher.id)
                            } else {
                                greetingDecisionEngine.isGuestOnCooldown(cand.trackingId, validEmbedding)
                            }
                        }
                        if (onCooldown) {
                            continue
                        }
                    }

                    chosenCandidate = cand
                    chosenAligned = aligned
                    chosenEmbedding = validEmbedding
                    chosenMatch = match
                    chosenFaceNetMs = fnMs
                    break
                }

                val activeCandidate = chosenCandidate ?: fallbackCandidate
                val activeAligned = chosenAligned ?: fallbackAligned
                val activeEmbedding = chosenEmbedding ?: fallbackEmbedding
                val activeMatch = chosenMatch ?: fallbackMatch
                val faceNetMs = if (chosenCandidate != null) chosenFaceNetMs else fallbackFaceNetMs

                if (activeCandidate == null || activeAligned == null ||
                    activeEmbedding == null || activeMatch == null
                ) {
                    synchronized(decisionLock) {
                        greetingDecisionEngine.onNoFace()
                    }
                    val activeGreeting = resolveActiveGreeting(GreetingEvent.Idle)
                    val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                    _uiState.update {
                        it.copy(
                            alignedFace = null,
                            mlKitMs = mlKitMs,
                            faceNetMs = 0L,
                            genderMs = 0L,
                            totalMs = totalMs,
                            faceWidthRatio = primaryCandidate.faceWidthRatio,
                            headYawDegrees = primaryCandidate.headYawDegrees,
                            faceOffsetX = 0f,
                            faceOffsetY = 0f,
                            topMatchName = null,
                            matchScore = 0f,
                            matchMargin = 0f,
                            gender = null,
                            genderConfidence = 0f,
                            age = 0,
                            greetingEvent = activeGreeting,
                            statusLabel = "Missing landmarks · $frameSizeLabel · $delegateLabel",
                            isFaceDetected = false
                        )
                    }
                    return
                }

                val box = activeCandidate.face.boundingBox
                val offsetX = (((box.exactCenterX() / uprightMirrored.width.toFloat()) - 0.5f) * 2f)
                    .coerceIn(-1f, 1f)
                val offsetY = (((box.exactCenterY() / uprightMirrored.height.toFloat()) - 0.5f) * 2f)
                    .coerceIn(-1f, 1f)

                val isTeacherCandidate =
                    activeMatch.bestTeacher != null && activeMatch.bestScore >= skipGenderThreshold
                val shouldSkipGender = isTeacherCandidate ||
                    activeMatch.bestScore >= GRAY_ZONE_CUTOFF ||
                    synchronized(decisionLock) {
                        greetingDecisionEngine.isTrackLockedToTeacher(activeCandidate.trackingId) ||
                            greetingDecisionEngine.isGuestOnCooldown(activeCandidate.trackingId, activeEmbedding)
                    }

                var genderResult: GenderResult? = null
                var genderMs = 0L
                if (!shouldSkipGender) {
                    val genderCrop96 = faceAligner.extractGenderCrop96(uprightMirrored, box)
                    synchronized(engineLock) {
                        val gender = ensureEnginesInitialized()?.second
                        if (gender != null) {
                            val genderStartNs = SystemClock.elapsedRealtimeNanos()
                            genderResult = gender.classify(genderCrop96)
                            genderMs = (SystemClock.elapsedRealtimeNanos() - genderStartNs) / 1_000_000L
                        }
                    }
                }

                val decision = synchronized(decisionLock) {
                    greetingDecisionEngine.evaluate(
                        matchResult = activeMatch,
                        enrolledTeacherCount = teachers.size,
                        genderResult = genderResult,
                        trackingId = activeCandidate.trackingId,
                        embedding = activeEmbedding
                    )
                }
                val activeGreeting = resolveActiveGreeting(decision)

                val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L

                val nowMs = SystemClock.elapsedRealtime()
                val showHud = _uiState.value.settings.showDebugHud
                val previewBitmap = if (showHud &&
                    ((nowMs - lastPreviewUpdateMs) >= PREVIEW_THROTTLE_MS || _uiState.value.alignedFace == null)
                ) {
                    lastPreviewUpdateMs = nowMs
                    activeAligned.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    null
                }

                val baseStatus = activeMatch.bestTeacher?.displayName ?: "Aligned"
                _uiState.update {
                    it.copy(
                        alignedFace = if (showHud) (previewBitmap ?: it.alignedFace) else null,
                        mlKitMs = mlKitMs,
                        faceNetMs = faceNetMs,
                        genderMs = genderMs,
                        totalMs = totalMs,
                        faceWidthRatio = activeCandidate.faceWidthRatio,
                        headYawDegrees = activeCandidate.headYawDegrees,
                        faceOffsetX = offsetX,
                        faceOffsetY = offsetY,
                        topMatchName = activeMatch.bestTeacher?.displayName,
                        matchScore = activeMatch.bestScore,
                        matchMargin = activeMatch.marginOverSecondBest,
                        gender = genderResult?.gender,
                        genderConfidence = genderResult?.confidence ?: 0f,
                        age = genderResult?.age ?: 0,
                        enrolledCount = teachers.size,
                        greetingEvent = activeGreeting,
                        statusLabel = "$baseStatus · $frameSizeLabel · $delegateLabel",
                        isFaceDetected = true
                    )
                }
            }

            is GateEvaluation.Dropped -> {
                if (!adminPaused) {
                    synchronized(decisionLock) {
                        greetingDecisionEngine.onNoFace()
                    }
                }
                val activeGreeting = if (adminPaused) GreetingEvent.Idle else resolveActiveGreeting(GreetingEvent.Idle)
                val totalMs = (SystemClock.elapsedRealtimeNanos() - frameStartNs) / 1_000_000L
                val reasonLabel = when (evaluation.reason) {
                    DropReason.YAW_TOO_LARGE -> "Dropped: Yaw > 30°"
                    DropReason.FACE_TOO_SMALL -> String.format(
                        Locale.US,
                        "Dropped: Width < %.2f",
                        faceDetectorGate.minFaceWidthRatio
                    )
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
                        faceOffsetX = 0f,
                        faceOffsetY = 0f,
                        topMatchName = null,
                        matchScore = 0f,
                        matchMargin = 0f,
                        gender = null,
                        genderConfidence = 0f,
                        age = 0,
                        greetingEvent = activeGreeting,
                        statusLabel = "$reasonLabel · $frameSizeLabel · $delegateLabel",
                        isFaceDetected = false
                    )
                }
            }

            GateEvaluation.NoFace -> {
                if (!adminPaused) {
                    synchronized(decisionLock) {
                        greetingDecisionEngine.onNoFace()
                    }
                }
                val activeGreeting = if (adminPaused) GreetingEvent.Idle else resolveActiveGreeting(GreetingEvent.Idle)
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
                        faceOffsetX = 0f,
                        faceOffsetY = 0f,
                        topMatchName = null,
                        matchScore = 0f,
                        matchMargin = 0f,
                        gender = null,
                        genderConfidence = 0f,
                        age = 0,
                        greetingEvent = activeGreeting,
                        statusLabel = "No face · $frameSizeLabel · $delegateLabel",
                        isFaceDetected = false
                    )
                }
            }
        }
    }

    private fun resolveActiveGreeting(decision: GreetingEvent): GreetingEvent {
        val nowElapsed = SystemClock.elapsedRealtime()
        return when (decision) {
            is GreetingEvent.Greet -> {
                audioPlayer.play(decision.audioKey, decision.displayText)
                greetHoldUntilMs = nowElapsed + GREET_HOLD_MS
                greetHoldJob?.cancel()
                greetHoldJob = viewModelScope.launch {
                    delay(GREET_HOLD_MS)
                    _uiState.update { state ->
                        if (state.greetingEvent == decision) {
                            state.copy(greetingEvent = GreetingEvent.Idle)
                        } else {
                            state
                        }
                    }
                }
                decision
            }

            GreetingEvent.Verifying -> {
                if (nowElapsed < greetHoldUntilMs) {
                    _uiState.value.greetingEvent
                } else {
                    GreetingEvent.Verifying
                }
            }

            GreetingEvent.Idle -> {
                if (nowElapsed < greetHoldUntilMs) {
                    _uiState.value.greetingEvent
                } else {
                    GreetingEvent.Idle
                }
            }
        }
    }

    override fun onCleared() {
        greetHoldJob?.cancel()
        pendingLiveCaptureRef.getAndSet(null)?.complete(null)
        cameraController.shutdown()
        faceDetectorGate.close()
        audioPlayer.release()
        enrollmentManager.close()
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
        const val PREVIEW_THROTTLE_MS = 150L
        const val GRAY_ZONE_CUTOFF = 0.32f
        const val GREET_HOLD_MS = 3_500L
        const val LIVE_CAPTURE_TIMEOUT_MS = 1_500L
    }
}
