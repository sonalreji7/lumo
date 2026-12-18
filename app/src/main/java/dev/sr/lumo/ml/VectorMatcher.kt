package dev.sr.lumo.ml

import dev.sr.lumo.data.TeacherProfile

data class MatchResult(
    val bestTeacher: TeacherProfile?,
    val bestScore: Float,
    val marginOverSecondBest: Float
)

/**
 * Multi-vector cosine similarity matcher over L2-normalized embeddings.
 */
class VectorMatcher {

    fun match(queryEmbedding: FloatArray, teachers: List<TeacherProfile>): MatchResult {
        if (teachers.isEmpty()) {
            return MatchResult(
                bestTeacher = null,
                bestScore = 0f,
                marginOverSecondBest = 0f
            )
        }

        var bestTeacher: TeacherProfile? = null
        var bestScore = Float.NEGATIVE_INFINITY
        var secondBestScore = Float.NEGATIVE_INFINITY

        for (teacher in teachers) {
            var teacherMax = Float.NEGATIVE_INFINITY
            for (embedding in teacher.embeddings) {
                val score = dotProduct(queryEmbedding, embedding)
                if (score > teacherMax) {
                    teacherMax = score
                }
            }
            if (teacherMax == Float.NEGATIVE_INFINITY) continue

            if (teacherMax > bestScore) {
                secondBestScore = bestScore
                bestScore = teacherMax
                bestTeacher = teacher
            } else if (teacherMax > secondBestScore) {
                secondBestScore = teacherMax
            }
        }

        if (bestTeacher == null) {
            return MatchResult(
                bestTeacher = null,
                bestScore = 0f,
                marginOverSecondBest = 0f
            )
        }

        val margin = if (secondBestScore == Float.NEGATIVE_INFINITY) {
            bestScore
        } else {
            bestScore - secondBestScore
        }

        return MatchResult(
            bestTeacher = bestTeacher,
            bestScore = bestScore,
            marginOverSecondBest = margin
        )
    }

    private fun dotProduct(a: FloatArray, b: List<Float>): Float {
        if (a.size != b.size) return Float.NEGATIVE_INFINITY
        var sum = 0f
        for (i in a.indices) {
            sum += a[i] * b[i]
        }
        return sum
    }
}
