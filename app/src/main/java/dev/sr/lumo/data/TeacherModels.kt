package dev.sr.lumo.data

import kotlinx.serialization.Serializable

@Serializable
data class TeacherProfile(
    val id: String,
    val displayName: String,
    val spokenName: String,
    val thumbnailPath: String,
    val embeddings: List<List<Float>>,
    val honorific: String = "",
    val department: String = ""
)
