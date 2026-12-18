package dev.sr.lumo.domain

import dev.sr.lumo.ml.GenderResult
import dev.sr.lumo.ml.MatchResult
import java.util.Calendar

/**
 * Pure Kotlin state machine that converts per-frame recognition + gender results
 * into debounced, cooldown-protected [GreetingEvent]s.
 */
class GreetingDecisionEngine(
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val hourProvider: () -> Int = { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) },
    @Volatile private var teacherCooldownMs: Long = DEFAULT_TEACHER_COOLDOWN_MS,
    @Volatile private var guestCooldownMs: Long = DEFAULT_GUEST_COOLDOWN_MS
) {

    private val cooldownTimestamps = HashMap<String, Long>()
    private val trackToTeacherId = HashMap<Int, String>()
    private val recentGreetedFaces = ArrayDeque<GreetedFaceRecord>()
    private var lastAnyGreetingMs: Long? = null

    private var pendingTeacherId: String? = null
    private var pendingTeacherCount = 0

    private var pendingGender: String? = null
    private var pendingGenderFrames = 0
    private var pendingGenderConsistent = false
    private var pendingGuestTrackingId: Int? = null

    @Volatile
    private var highMatchThreshold: Float = DEFAULT_HIGH_MATCH_THRESHOLD
    @Volatile
    private var mediumMatchThreshold: Float = DEFAULT_MEDIUM_MATCH_THRESHOLD

    fun updateCooldowns(teacherMs: Long, guestMs: Long) {
        teacherCooldownMs = teacherMs.coerceAtLeast(0L)
        guestCooldownMs = guestMs.coerceAtLeast(0L)
    }

    fun updateMatchThreshold(highThreshold: Float) {
        val clamped = highThreshold.coerceIn(MIN_MATCH_THRESHOLD, MAX_MATCH_THRESHOLD)
        highMatchThreshold = clamped
        mediumMatchThreshold = (clamped - 0.13f).coerceAtLeast(MIN_MEDIUM_THRESHOLD)
    }

    fun isTeacherOnCooldown(teacherId: String): Boolean {
        val now = timeProvider()
        return isWithinGlobalGap(now) || isOnCooldown(teacherId, teacherCooldownMs, now)
    }

    fun isTrackLockedToTeacher(trackingId: Int?): Boolean =
        trackingId != null && trackToTeacherId.containsKey(trackingId)

    fun isGuestOnCooldown(trackingId: Int?, embedding: FloatArray? = null): Boolean {
        val now = timeProvider()
        return isWithinGlobalGap(now) ||
            isOnCooldown(guestCooldownKey(trackingId), guestCooldownMs, now) ||
            isOnCooldown(GUEST_OVERLAP_KEY, GUEST_OVERLAP_FLOOR_MS, now) ||
            isEmbeddingOnCooldownAt(embedding, now)
    }

    fun resetCooldowns() {
        cooldownTimestamps.clear()
        recentGreetedFaces.clear()
        lastAnyGreetingMs = null
        onNoFace()
    }

    fun evaluate(
        matchResult: MatchResult,
        enrolledTeacherCount: Int,
        genderResult: GenderResult?,
        trackingId: Int? = null,
        embedding: FloatArray? = null
    ): GreetingEvent {
        val now = timeProvider()
        val (slot, salutation) = resolveTimeSlot(hourProvider())

        val teacher = matchResult.bestTeacher
        val score = matchResult.bestScore
        val margin = matchResult.marginOverSecondBest
        val singleTeacher = enrolledTeacherCount == 1

        // 1. Two-tier teacher match branch
        if (teacher != null && score >= mediumMatchThreshold) {
            resetGuestBuffer()

            val isHighConfidence =
                score >= highMatchThreshold && (margin >= HIGH_MARGIN_THRESHOLD || singleTeacher)
            val isMediumConfidence =
                margin >= MEDIUM_MARGIN_THRESHOLD || singleTeacher

            if (isHighConfidence || isMediumConfidence) {
                if (trackingId != null) {
                    trackToTeacherId[trackingId] = teacher.id
                }
            }

            if (isWithinGlobalGap(now)) {
                resetTeacherBuffer()
                return GreetingEvent.Idle
            }

            if (isHighConfidence) {
                resetTeacherBuffer()
                return tryGreetTeacher(teacher.id, teacher.displayName, slot, salutation, now, embedding)
            }

            if (isMediumConfidence) {
                if (isOnCooldown(teacher.id, teacherCooldownMs, now)) {
                    resetTeacherBuffer()
                    return GreetingEvent.Idle
                }

                if (pendingTeacherId == teacher.id) {
                    pendingTeacherCount++
                } else {
                    pendingTeacherId = teacher.id
                    pendingTeacherCount = 1
                }

                return if (pendingTeacherCount >= REQUIRED_CONSECUTIVE_FRAMES) {
                    resetTeacherBuffer()
                    tryGreetTeacher(teacher.id, teacher.displayName, slot, salutation, now, embedding)
                } else {
                    GreetingEvent.Verifying
                }
            }
        }

        // 2. Unknown guest branch — guard against teacher gray-zone, locked tracks, global gap, and recent faces
        resetTeacherBuffer()

        if (score >= GRAY_ZONE_SCORE_THRESHOLD ||
            isTrackLockedToTeacher(trackingId) ||
            isWithinGlobalGap(now) ||
            isEmbeddingOnCooldownAt(embedding, now)
        ) {
            resetGuestBuffer()
            return GreetingEvent.Idle
        }

        val guestKey = guestCooldownKey(trackingId)
        if (isOnCooldown(guestKey, guestCooldownMs, now) ||
            isOnCooldown(GUEST_OVERLAP_KEY, GUEST_OVERLAP_FLOOR_MS, now)
        ) {
            resetGuestBuffer()
            return GreetingEvent.Idle
        }

        if (pendingGuestTrackingId != trackingId) {
            resetGuestBuffer()
            pendingGuestTrackingId = trackingId
        }

        val confidentGender = genderResult
            ?.takeIf { it.confidence >= GENDER_CONFIDENCE_THRESHOLD && (it.gender == "M" || it.gender == "F") }
            ?.gender

        if (pendingGenderFrames == 0) {
            pendingGender = confidentGender
            pendingGenderConsistent = confidentGender != null
            pendingGenderFrames = 1
            return GreetingEvent.Verifying
        }

        if (confidentGender == null || confidentGender != pendingGender) {
            pendingGenderConsistent = false
        }

        if (pendingGenderFrames < REQUIRED_GUEST_GENDER_FRAMES - 1) {
            pendingGenderFrames++
            return GreetingEvent.Verifying
        }

        val agreedGender = if (pendingGenderConsistent) pendingGender else null
        resetGuestBuffer()
        pruneExpiredGuestCooldowns(now)
        cooldownTimestamps[guestKey] = now
        cooldownTimestamps[GUEST_OVERLAP_KEY] = now
        lastAnyGreetingMs = now
        recordGreetedFace(embedding = embedding, now = now, isTeacher = false)

        return when (agreedGender) {
            "M" -> GreetingEvent.Greet(
                displayText = "$salutation, Sir!",
                audioKey = "${slot}_sir",
                isTeacher = false
            )

            "F" -> GreetingEvent.Greet(
                displayText = "$salutation, Madam!",
                audioKey = "${slot}_madam",
                isTeacher = false
            )

            else -> GreetingEvent.Greet(
                displayText = "$salutation! Welcome!",
                audioKey = "${slot}_welcome",
                isTeacher = false
            )
        }
    }

    fun onNoFace() {
        trackToTeacherId.clear()
        resetTeacherBuffer()
        resetGuestBuffer()
    }

    fun resetTeacherCooldown(teacherId: String) {
        cooldownTimestamps.remove(teacherId)
    }

    fun resetAllCooldowns() {
        resetCooldowns()
    }

    private fun tryGreetTeacher(
        teacherId: String,
        displayName: String,
        slot: String,
        salutation: String,
        now: Long,
        embedding: FloatArray?
    ): GreetingEvent {
        if (isWithinGlobalGap(now) || isOnCooldown(teacherId, teacherCooldownMs, now)) {
            return GreetingEvent.Idle
        }
        cooldownTimestamps[teacherId] = now
        lastAnyGreetingMs = now
        recordGreetedFace(embedding = embedding, now = now, isTeacher = true)
        return GreetingEvent.Greet(
            displayText = "$salutation, $displayName!",
            audioKey = "${slot}_${teacherId}",
            isTeacher = true
        )
    }

    private fun recordGreetedFace(embedding: FloatArray?, now: Long, isTeacher: Boolean) {
        if (embedding == null || embedding.isEmpty()) return
        if (recentGreetedFaces.size >= MAX_RECENT_GREETED_FACES) {
            recentGreetedFaces.removeFirst()
        }
        recentGreetedFaces.addLast(
            GreetedFaceRecord(
                embedding = embedding.copyOf(),
                timestamp = now,
                isTeacher = isTeacher
            )
        )
    }

    private fun isEmbeddingOnCooldownAt(embedding: FloatArray?, now: Long): Boolean {
        if (embedding == null || embedding.isEmpty()) return false
        for (entry in recentGreetedFaces) {
            val cooldown = if (entry.isTeacher) teacherCooldownMs else guestCooldownMs
            if ((now - entry.timestamp) < cooldown &&
                dotProduct(embedding, entry.embedding) >= RECENT_FACE_SIMILARITY_THRESHOLD
            ) {
                return true
            }
        }
        return false
    }

    private fun dotProduct(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) {
            sum += a[i] * b[i]
        }
        return sum
    }

    private fun isWithinGlobalGap(now: Long): Boolean {
        val last = lastAnyGreetingMs ?: return false
        return (now - last) < GLOBAL_MIN_GREET_GAP_MS
    }

    private fun guestCooldownKey(trackingId: Int?): String =
        if (trackingId != null) "guest_$trackingId" else GUEST_COOLDOWN_KEY

    private fun pruneExpiredGuestCooldowns(now: Long) {
        if (cooldownTimestamps.size <= 32) return
        val iterator = cooldownTimestamps.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.startsWith("guest_") && (now - entry.value) >= guestCooldownMs) {
                iterator.remove()
            }
        }
    }

    private fun isOnCooldown(key: String, cooldownMs: Long, now: Long): Boolean {
        val lastGreet = cooldownTimestamps[key] ?: return false
        return (now - lastGreet) < cooldownMs
    }

    private fun resetTeacherBuffer() {
        pendingTeacherId = null
        pendingTeacherCount = 0
    }

    private fun resetGuestBuffer() {
        pendingGender = null
        pendingGenderFrames = 0
        pendingGenderConsistent = false
        pendingGuestTrackingId = null
    }

    private fun resolveTimeSlot(hourOfDay: Int): Pair<String, String> = when {
        hourOfDay < 12 -> "morning" to "Good morning"
        hourOfDay <= 16 -> "afternoon" to "Good afternoon"
        else -> "evening" to "Good evening"
    }

    private data class GreetedFaceRecord(
        val embedding: FloatArray,
        val timestamp: Long,
        val isTeacher: Boolean
    )

    companion object {
        private const val DEFAULT_HIGH_MATCH_THRESHOLD = 0.55f
        private const val DEFAULT_MEDIUM_MATCH_THRESHOLD = 0.42f
        private const val MIN_MATCH_THRESHOLD = 0.35f
        private const val MAX_MATCH_THRESHOLD = 0.75f
        private const val MIN_MEDIUM_THRESHOLD = 0.30f
        private const val GRAY_ZONE_SCORE_THRESHOLD = 0.32f
        private const val HIGH_MARGIN_THRESHOLD = 0.08f
        private const val MEDIUM_MARGIN_THRESHOLD = 0.06f
        private const val GENDER_CONFIDENCE_THRESHOLD = 0.90f
        private const val RECENT_FACE_SIMILARITY_THRESHOLD = 0.45f

        private const val REQUIRED_CONSECUTIVE_FRAMES = 2
        private const val REQUIRED_GUEST_GENDER_FRAMES = 3
        private const val MAX_RECENT_GREETED_FACES = 6
        private const val GLOBAL_MIN_GREET_GAP_MS = 4_000L
        private const val DEFAULT_TEACHER_COOLDOWN_MS = 10_000L
        private const val DEFAULT_GUEST_COOLDOWN_MS = 5_000L
        private const val GUEST_OVERLAP_FLOOR_MS = 2_000L
        private const val GUEST_COOLDOWN_KEY = "__guest__"
        private const val GUEST_OVERLAP_KEY = "__guest_overlap__"
    }
}
