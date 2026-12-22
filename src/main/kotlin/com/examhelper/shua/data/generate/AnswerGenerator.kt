package com.examhelper.shua.data.generate

import com.examhelper.shua.data.db.QuestionType
import com.examhelper.shua.data.model.JudgeOptions
import com.examhelper.shua.data.repo.StudyRepository

object AnswerGenerator {
    fun answersMatch(first: String?, second: String?, type: QuestionType): Boolean {
        val left = first?.trim().orEmpty()
        val right = second?.trim().orEmpty()
        if (left.isEmpty() || right.isEmpty()) return false
        if (type == QuestionType.JUDGE) {
            val leftLetter = JudgeOptions.letterFor(left)
            val rightLetter = JudgeOptions.letterFor(right)
            if (leftLetter != null && rightLetter != null) return leftLetter == rightLetter
        }
        if (StudyRepository.normalizeText(left) == StudyRepository.normalizeText(right)) return true
        return when (type) {
            QuestionType.SINGLE, QuestionType.MULTIPLE, QuestionType.JUDGE -> {
                val leftLetters = left.uppercase().filter { it in 'A'..'Z' }.toSet()
                val rightLetters = right.uppercase().filter { it in 'A'..'Z' }.toSet()
                leftLetters.isNotEmpty() && leftLetters == rightLetters
            }
            else -> false
        }
    }
}