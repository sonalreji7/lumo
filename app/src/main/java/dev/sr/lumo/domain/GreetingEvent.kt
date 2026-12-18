package dev.sr.lumo.domain

sealed interface GreetingEvent {
    data object Idle : GreetingEvent
    data object Verifying : GreetingEvent
    data class Greet(
        val displayText: String,
        val audioKey: String,
        val isTeacher: Boolean
    ) : GreetingEvent
}
