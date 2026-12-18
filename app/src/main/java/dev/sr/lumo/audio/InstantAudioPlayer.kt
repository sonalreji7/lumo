package dev.sr.lumo.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Plays pre-baked WAV greetings via [SoundPool] for sub-5ms playback and bakes
 * missing generic/teacher WAVs offline via [TextToSpeech.synthesizeToFile].
 */
class InstantAudioPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val audioDir = File(appContext.filesDir, "audio").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .build()

    private val soundIds = ConcurrentHashMap<String, Int>()
    private val pendingUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val bakeMutex = Mutex()
    private val ttsReady = CompletableDeferred<Boolean>()
    private val didSilentWarmup = AtomicBoolean(false)

    @Volatile
    private var ttsInstance: TextToSpeech? = null
    @Volatile
    private var isReleased = false

    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit

        override fun onDone(utteranceId: String?) {
            if (utteranceId != null) {
                pendingUtterances.remove(utteranceId)?.complete(true)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            if (utteranceId != null) {
                pendingUtterances.remove(utteranceId)?.complete(false)
            }
        }

        override fun onError(utteranceId: String?, errorCode: Int) {
            if (utteranceId != null) {
                pendingUtterances.remove(utteranceId)?.complete(false)
            }
        }
    }

    init {
        soundPool.setOnLoadCompleteListener { pool, sampleId, status ->
            if (status == 0 && !isReleased && didSilentWarmup.compareAndSet(false, true)) {
                pool.play(sampleId, 0f, 0f, 0, 0, 1f)
            }
        }
        scope.launch {
            initializeGenerics()
        }
    }

    private suspend fun initializeGenerics() {
        loadExistingWavs()
        if (isReleased) return

        val currentSlot = currentTimeSlot()
        val orderedPhrases = GENERIC_PHRASES.sortedBy { (key, _) ->
            if (key.startsWith("${currentSlot}_")) 0 else 1
        }

        val missingGenerics = orderedPhrases.filter { (key, _) ->
            val file = File(audioDir, "$key.wav")
            !file.exists() || file.length() <= WAV_HEADER_BYTES
        }

        if (missingGenerics.isNotEmpty()) {
            for ((key, phrase) in missingGenerics) {
                if (isReleased) break
                val baked = synthesizeAndLoad(key, phrase)
                if (baked == null) break
            }
            loadExistingWavs()
        }
    }

    suspend fun bakeAndLoadTeacher(teacherId: String, spokenName: String) {
        withContext(Dispatchers.IO) {
            if (isReleased) return@withContext
            val cleanName = spokenName.trim().ifEmpty { "Teacher" }
            val entries = listOf(
                "morning_$teacherId" to "Good morning, $cleanName!",
                "afternoon_$teacherId" to "Good afternoon, $cleanName!",
                "evening_$teacherId" to "Good evening, $cleanName!"
            )
            for ((key, phrase) in entries) {
                if (isReleased) break
                synthesizeAndLoad(key, phrase, overwrite = true)
            }
        }
    }

    fun speakPreview(spokenName: String) {
        if (isReleased) return
        val cleanName = spokenName.trim().ifEmpty { "Teacher" }
        scope.launch {
            val tts = ensureTts() ?: return@launch
            val greeting = when (currentTimeSlot()) {
                "morning" -> "Good morning, $cleanName!"
                "afternoon" -> "Good afternoon, $cleanName!"
                else -> "Good evening, $cleanName!"
            }
            tts.speak(greeting, TextToSpeech.QUEUE_FLUSH, null, "preview_${System.nanoTime()}")
        }
    }

    fun removeTeacherAudio(teacherId: String) {
        for (slot in listOf("morning", "afternoon", "evening")) {
            val key = "${slot}_$teacherId"
            soundIds.remove(key)?.let { sampleId ->
                if (!isReleased) {
                    soundPool.unload(sampleId)
                }
            }
            val file = File(audioDir, "$key.wav")
            if (file.exists()) {
                file.delete()
            }
        }
    }

    fun reloadAllAudio() {
        if (isReleased) return
        soundIds.values.forEach { sampleId ->
            soundPool.unload(sampleId)
        }
        soundIds.clear()
        loadExistingWavs()
    }

    fun play(audioKey: String) {
        if (isReleased) return
        val soundId = soundIds[audioKey] ?: return
        soundPool.play(soundId, 1f, 1f, 1, 0, 1f)
    }

    fun release() {
        if (isReleased) return
        isReleased = true
        scope.cancel()
        ttsReady.complete(false)
        pendingUtterances.values.forEach { it.complete(false) }
        pendingUtterances.clear()
        soundIds.clear()
        soundPool.release()
        ttsInstance?.apply {
            stop()
            shutdown()
        }
        ttsInstance = null
    }

    private fun loadExistingWavs() {
        if (isReleased) return
        val wavFiles = audioDir.listFiles { file ->
            file.isFile && file.extension.equals("wav", ignoreCase = true) && file.length() > WAV_HEADER_BYTES
        } ?: return

        for (file in wavFiles) {
            val key = file.nameWithoutExtension
            if (!soundIds.containsKey(key)) {
                val id = soundPool.load(file.absolutePath, 1)
                if (id != 0) {
                    soundIds[key] = id
                }
            }
        }
    }

    private suspend fun synthesizeAndLoad(
        key: String,
        phrase: String,
        overwrite: Boolean = false
    ): File? {
        return bakeMutex.withLock {
            if (isReleased) return@withLock null
            val outFile = File(audioDir, "$key.wav")
            if (!overwrite && outFile.exists() && outFile.length() > WAV_HEADER_BYTES) {
                if (!soundIds.containsKey(key)) {
                    val id = soundPool.load(outFile.absolutePath, 1)
                    if (id != 0) soundIds[key] = id
                }
                return@withLock outFile
            }
            if (overwrite) {
                soundIds.remove(key)?.let { soundPool.unload(it) }
                if (outFile.exists()) outFile.delete()
            }

            val tts = ensureTts() ?: return@withLock null
            val utteranceId = "${key}_${System.nanoTime()}"
            val deferred = CompletableDeferred<Boolean>()
            pendingUtterances[utteranceId] = deferred

            val status = tts.synthesizeToFile(phrase, null, outFile, utteranceId)
            if (status != TextToSpeech.SUCCESS) {
                pendingUtterances.remove(utteranceId)
                return@withLock null
            }

            val succeeded = withTimeoutOrNull(SYNTHESIS_TIMEOUT_MS) { deferred.await() } ?: false
            pendingUtterances.remove(utteranceId)

            if (succeeded && outFile.exists() && outFile.length() > WAV_HEADER_BYTES) {
                val id = soundPool.load(outFile.absolutePath, 1)
                if (id != 0) {
                    soundIds[key] = id
                }
                outFile
            } else {
                outFile.delete()
                null
            }
        }
    }

    private suspend fun ensureTts(): TextToSpeech? {
        if (isReleased) return null
        ttsInstance?.let { instance ->
            return if (ttsReady.await()) instance else null
        }

        withContext(Dispatchers.Main.immediate) {
            if (ttsInstance == null && !isReleased) {
                ttsInstance = TextToSpeech(appContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        val engine = ttsInstance
                        if (engine != null) {
                            val enIn = Locale.Builder().setLanguage("en").setRegion("IN").build()
                            val langResult = engine.setLanguage(enIn)
                            if (langResult == TextToSpeech.LANG_MISSING_DATA ||
                                langResult == TextToSpeech.LANG_NOT_SUPPORTED
                            ) {
                                engine.setLanguage(Locale.US)
                            }
                            engine.setOnUtteranceProgressListener(utteranceListener)
                        }
                        ttsReady.complete(true)
                    } else {
                        ttsReady.complete(false)
                    }
                }
            }
        }

        return if (ttsReady.await()) ttsInstance else null
    }

    private fun currentTimeSlot(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when {
            hour < 12 -> "morning"
            hour <= 16 -> "afternoon"
            else -> "evening"
        }
    }

    companion object {
        private const val WAV_HEADER_BYTES = 44L
        private const val SYNTHESIS_TIMEOUT_MS = 10_000L

        private val GENERIC_PHRASES = listOf(
            "morning_sir" to "Good morning, Sir!",
            "morning_madam" to "Good morning, Madam!",
            "morning_welcome" to "Good morning! Welcome!",
            "afternoon_sir" to "Good afternoon, Sir!",
            "afternoon_madam" to "Good afternoon, Madam!",
            "afternoon_welcome" to "Good afternoon! Welcome!",
            "evening_sir" to "Good evening, Sir!",
            "evening_madam" to "Good evening, Madam!",
            "evening_welcome" to "Good evening! Welcome!"
        )
    }
}
