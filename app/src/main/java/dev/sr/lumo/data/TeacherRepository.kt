package dev.sr.lumo.data

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream

/**
 * Persists enrolled [TeacherProfile] records to `filesDir/teachers.json` and
 * face thumbnails to `filesDir/thumbnails/{id}.jpg`.
 */
class TeacherRepository(context: Context) {

    private val filesDir = context.applicationContext.filesDir
    private val teachersFile = File(filesDir, "teachers.json")
    private val thumbnailsDir = File(filesDir, "thumbnails").apply { mkdirs() }

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }

    private val repoLock = Any()

    private val _teachers = MutableStateFlow<List<TeacherProfile>>(emptyList())
    val teachers: StateFlow<List<TeacherProfile>> = _teachers.asStateFlow()

    fun loadAll(): List<TeacherProfile> {
        synchronized(repoLock) {
            if (!teachersFile.exists()) {
                _teachers.value = emptyList()
                return emptyList()
            }
            val parsed = try {
                val raw = teachersFile.readText()
                if (raw.isBlank()) emptyList() else json.decodeFromString<List<TeacherProfile>>(raw)
            } catch (_: Throwable) {
                emptyList()
            }

            // Normalize thumbnail paths after cross-device ZIP restore if local JPEG exists.
            val normalized = parsed.map { teacher ->
                val expectedThumb = File(thumbnailsDir, "${teacher.id}.jpg")
                if (expectedThumb.exists()) {
                    teacher.copy(thumbnailPath = expectedThumb.absolutePath)
                } else {
                    teacher
                }
            }
            _teachers.value = normalized
            return normalized
        }
    }

    fun saveTeacher(profile: TeacherProfile, thumbnailBitmap: Bitmap? = null): TeacherProfile {
        synchronized(repoLock) {
            thumbnailsDir.mkdirs()
            val thumbFile = File(thumbnailsDir, "${profile.id}.jpg")
            val finalProfile = if (thumbnailBitmap != null) {
                FileOutputStream(thumbFile).use { out ->
                    thumbnailBitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                }
                profile.copy(thumbnailPath = thumbFile.absolutePath)
            } else if (profile.thumbnailPath.isBlank() && thumbFile.exists()) {
                profile.copy(thumbnailPath = thumbFile.absolutePath)
            } else {
                profile
            }

            val current = _teachers.value.toMutableList()
            val existingIdx = current.indexOfFirst { it.id == finalProfile.id }
            if (existingIdx >= 0) {
                current[existingIdx] = finalProfile
            } else {
                current.add(finalProfile)
            }

            writeTeachersAtomically(current)
            _teachers.value = current
            return finalProfile
        }
    }

    fun deleteTeacher(id: String) {
        synchronized(repoLock) {
            val current = _teachers.value.filterNot { it.id == id }
            writeTeachersAtomically(current)
            _teachers.value = current

            val thumbFile = File(thumbnailsDir, "$id.jpg")
            if (thumbFile.exists()) {
                thumbFile.delete()
            }
        }
    }

    private fun writeTeachersAtomically(list: List<TeacherProfile>) {
        val tempFile = File(filesDir, "teachers.json.tmp")
        tempFile.writeText(json.encodeToString(list))
        if (!tempFile.renameTo(teachersFile)) {
            teachersFile.writeText(json.encodeToString(list))
            tempFile.delete()
        }
    }
}
