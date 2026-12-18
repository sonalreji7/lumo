package dev.sr.lumo.ml

import dev.sr.lumo.data.TeacherProfile

data class MatchResult(
    val bestTeacher: TeacherProfile?,
    val bestScore: Float,
    val marginOverSecondBest: Float
)

/**
 * Multi-vector cosine similarity matcher over L2-normalized embeddings.
 * Flattens all enrolled embeddings into a single contiguous [FloatArray] paired with
 * an [IntArray] mapping each row to its teacher index for zero-allocation scanning.
 */
class VectorMatcher {

    private class GalleryIndex(
        val teachers: List<TeacherProfile>,
        val flatEmbeddings: FloatArray,
        val rowToTeacherIndex: IntArray,
        val totalRows: Int,
        val embeddingDim: Int
    )

    @Volatile
    private var galleryIndex: GalleryIndex = EMPTY_INDEX

    fun updateGallery(teachers: List<TeacherProfile>) {
        if (teachers.isEmpty()) {
            galleryIndex = EMPTY_INDEX
            return
        }

        var dim = EMBEDDING_DIM
        var validRowCount = 0
        for (teacher in teachers) {
            for (emb in teacher.embeddings) {
                if (emb.isNotEmpty()) {
                    if (validRowCount == 0) {
                        dim = emb.size
                    }
                    if (emb.size == dim) {
                        validRowCount++
                    }
                }
            }
        }

        if (validRowCount == 0) {
            galleryIndex = GalleryIndex(
                teachers = teachers,
                flatEmbeddings = FloatArray(0),
                rowToTeacherIndex = IntArray(0),
                totalRows = 0,
                embeddingDim = dim
            )
            return
        }

        val flat = FloatArray(validRowCount * dim)
        val rowToTeacher = IntArray(validRowCount)
        var row = 0
        var flatOffset = 0

        for (teacherIdx in teachers.indices) {
            val embeddings = teachers[teacherIdx].embeddings
            for (embIdx in embeddings.indices) {
                val emb = embeddings[embIdx]
                if (emb.size == dim) {
                    rowToTeacher[row] = teacherIdx
                    for (i in 0 until dim) {
                        flat[flatOffset + i] = emb[i]
                    }
                    row++
                    flatOffset += dim
                }
            }
        }

        galleryIndex = GalleryIndex(
            teachers = teachers,
            flatEmbeddings = flat,
            rowToTeacherIndex = rowToTeacher,
            totalRows = validRowCount,
            embeddingDim = dim
        )
    }

    fun match(queryEmbedding: FloatArray): MatchResult {
        val snapshot = galleryIndex
        val teachers = snapshot.teachers
        val totalRows = snapshot.totalRows
        val dim = snapshot.embeddingDim

        if (teachers.isEmpty() || totalRows == 0 || queryEmbedding.size != dim) {
            return EMPTY_RESULT
        }

        val flat = snapshot.flatEmbeddings
        val rowToTeacher = snapshot.rowToTeacherIndex

        var bestTeacherIdx = -1
        var bestScore = Float.NEGATIVE_INFINITY
        var secondBestScore = Float.NEGATIVE_INFINITY

        var currentTeacherIdx = -1
        var currentTeacherMax = Float.NEGATIVE_INFINITY
        var baseOffset = 0

        for (row in 0 until totalRows) {
            val teacherIdx = rowToTeacher[row]
            if (teacherIdx != currentTeacherIdx) {
                if (currentTeacherIdx >= 0 && currentTeacherMax != Float.NEGATIVE_INFINITY) {
                    if (currentTeacherMax > bestScore) {
                        secondBestScore = bestScore
                        bestScore = currentTeacherMax
                        bestTeacherIdx = currentTeacherIdx
                    } else if (currentTeacherMax > secondBestScore) {
                        secondBestScore = currentTeacherMax
                    }
                }
                currentTeacherIdx = teacherIdx
                currentTeacherMax = Float.NEGATIVE_INFINITY
            }

            var dot = 0f
            for (i in 0 until dim) {
                dot += queryEmbedding[i] * flat[baseOffset + i]
            }
            if (dot > currentTeacherMax) {
                currentTeacherMax = dot
            }
            baseOffset += dim
        }

        if (currentTeacherIdx >= 0 && currentTeacherMax != Float.NEGATIVE_INFINITY) {
            if (currentTeacherMax > bestScore) {
                secondBestScore = bestScore
                bestScore = currentTeacherMax
                bestTeacherIdx = currentTeacherIdx
            } else if (currentTeacherMax > secondBestScore) {
                secondBestScore = currentTeacherMax
            }
        }

        if (bestTeacherIdx < 0) {
            return EMPTY_RESULT
        }

        val margin = if (secondBestScore == Float.NEGATIVE_INFINITY) {
            if (teachers.size > 1) 0f else bestScore
        } else {
            bestScore - secondBestScore
        }

        return MatchResult(
            bestTeacher = teachers[bestTeacherIdx],
            bestScore = bestScore,
            marginOverSecondBest = margin
        )
    }

    fun match(queryEmbedding: FloatArray, teachers: List<TeacherProfile>): MatchResult {
        if (galleryIndex.teachers !== teachers) {
            updateGallery(teachers)
        }
        return match(queryEmbedding)
    }

    fun passesGalleryMargin(
        result: MatchResult,
        teacherCount: Int,
        highThreshold: Float
    ): Boolean {
        if (result.bestTeacher == null) return false
        val mediumThreshold = (highThreshold - 0.13f).coerceAtLeast(MIN_MEDIUM_THRESHOLD)
        if (teacherCount <= 1) return result.bestScore >= mediumThreshold
        val isHigh = result.bestScore >= highThreshold &&
            result.marginOverSecondBest >= HIGH_MARGIN_THRESHOLD
        val isMedium = result.bestScore >= mediumThreshold &&
            result.marginOverSecondBest >= MEDIUM_MARGIN_THRESHOLD
        return isHigh || isMedium
    }

    private companion object {
        const val EMBEDDING_DIM = 512
        const val HIGH_MARGIN_THRESHOLD = 0.08f
        const val MEDIUM_MARGIN_THRESHOLD = 0.06f
        const val MIN_MEDIUM_THRESHOLD = 0.30f

        val EMPTY_INDEX = GalleryIndex(
            teachers = emptyList(),
            flatEmbeddings = FloatArray(0),
            rowToTeacherIndex = IntArray(0),
            totalRows = 0,
            embeddingDim = EMBEDDING_DIM
        )

        val EMPTY_RESULT = MatchResult(
            bestTeacher = null,
            bestScore = 0f,
            marginOverSecondBest = 0f
        )
    }
}
