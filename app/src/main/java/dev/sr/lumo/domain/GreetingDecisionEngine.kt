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

    private var pendingTeacherId: String? = null
    private var pendingTeacherCount = 0

    private var pendingGender: String? = null
    private var pendingGenderFrames = 0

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

    fun resetCooldowns() {
        cooldownTimestamps.clear()
        onNoFace()
    }

    fun evaluate(
        matchResult: MatchResult,
        enrolledTeacherCount: Int,
        genderResult: GenderResult?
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

            if (isHighConfidence) {
                resetTeacherBuffer()
                return tryGreetTeacher(teacher.id, teacher.displayName, slot, salutation, now)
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
                    tryGreetTeacher(teacher.id, teacher.displayName, slot, salutation, now)
                } else {
                    GreetingEvent.Verifying
                }
            }
        }

        // 2. Unknown guest branch (bestScore < 0.42f or no teacher match)
        resetTeacherBuffer()

        if (isOnCooldown(GUEST_COOLDOWN_KEY, guestCooldownMs, now)) {
            resetGuestBuffer()
            return GreetingEvent.Idle
        }

        val confidentGender = genderResult
            ?.takeIf { it.confidence >= GENDER_CONFIDENCE_THRESHOLD && (it.gender == "M" || it.gender == "F") }
            ?.gender

        if (pendingGenderFrames == 0) {
            pendingGender = confidentGender
            pendingGenderFrames = 1
            return GreetingEvent.Verifying
        }

        val firstGender = pendingGender
        resetGuestBuffer()
        cooldownTimestamps[GUEST_COOLDOWN_KEY] = now

        return when {
            firstGender != null && firstGender == confidentGender && firstGender == "M" ->
                GreetingEvent.Greet(
                    displayText = "$salutation, Sir!",
                    audioKey = "${slot}_sir",
                    isTeacher = false
                )

            firstGender != null && firstGender == confidentGender && firstGender == "F" ->
                GreetingEvent.Greet(
                    displayText = "$salutation, Madam!",
                    audioKey = "${slot}_madam",
                    isTeacher = false
                )

            else ->
                GreetingEvent.Greet(
                    displayText = "$salutation! Welcome!",
                    audioKey = "${slot}_welcome",
                    isTeacher = false
                )
        }
    }

    fun onNoFace() {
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
        now: Long
    ): GreetingEvent {
        if (isOnCooldown(teacherId, teacherCooldownMs, now)) {
            return GreetingEvent.Idle
        }
        cooldownTimestamps[teacherId] = now
        return GreetingEvent.Greet(
            displayText = "$salutation, $displayName!",
            audioKey = "${slot}_${teacherId}",
            isTeacher = true
        )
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
    }

    private fun resolveTimeSlot(hourOfDay: Int): Pair<String, String> = when {
        hourOfDay < 12 -> "morning" to "Good morning"
        hourOfDay <= 16 -> "afternoon" to "Good afternoon"
        else -> "evening" to "Good evening"
    }

    companion object {
        private const val DEFAULT_HIGH_MATCH_THRESHOLD = 0.55f
        private const val DEFAULT_MEDIUM_MATCH_THRESHOLD = 0.42f
        private const val MIN_MATCH_THRESHOLD = 0.35f
        private const val MAX_MATCH_THRESHOLD = 0.75f
        private const val MIN_MEDIUM_THRESHOLD = 0.30f
        private const val HIGH_MARGIN_THRESHOLD = 0.08f
        private const val MEDIUM_MARGIN_THRESHOLD = 0.06f
        private const val GENDER_CONFIDENCE_THRESHOLD = 0.85f

        private const val REQUIRED_CONSECUTIVE_FRAMES = 2
        private const val DEFAULT_TEACHER_COOLDOWN_MS = 10_000L
        private const val DEFAULT_GUEST_COOLDOWN_MS = 5_000L
        private const val GUEST_COOLDOWN_KEY = "__guest__"
    }
}
