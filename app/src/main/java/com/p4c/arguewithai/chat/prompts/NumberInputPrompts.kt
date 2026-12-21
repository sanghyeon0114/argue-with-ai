package com.p4c.arguewithai.chat.prompts

import com.p4c.arguewithai.utils.KeystrokeCounter
import kotlin.random.Random

/**
 * Baseline: Number Input Task (성찰 없는 타이핑)
 *
 * 1~9 숫자를 고유어(하나~아홉)로 무작위 나열해 제시하고, 그대로 따라 입력하게 한다.
 * Self-Affirmation 질문 2개와 맞춰 2번 질문(라운드)으로 진행한다.
 *
 * 라운드별 글자 수(공백 포함)는 Self-Affirmation 문장과 같게 맞춘다. [ROUND_CHARS]
 * - 1라운드 13글자 ↔ 질문 1 가치 문장 평균 약 12.9글자 (템플릿 4개 × 가치 7개 평균)
 * - 2라운드 16글자 ↔ 질문 2 행동 문장 앞부분 11글자 + 직접 쓰는 부분 예상 평균 5글자
 *   (예: "일찍 잔다" 수준)
 * 합계 29글자. 세션마다 수열을 새로 생성한다.
 *
 * 참고: 이 글자 수로 만들면 두벌식 타수는 1라운드 평균 약 27.6타, 2라운드 약 33.7타(합계 약 61타)로,
 * Self-Affirmation 고정 부분 약 51타 + 직접 쓰는 부분(5글자 ≈ 10타 남짓)과 비슷하다.
 */
class NumberInputScript(private val random: Random = Random.Default) : RuleBasedScript {

    companion object {
        val KOREAN_DIGITS: List<String> = listOf("하나", "둘", "셋", "넷", "다섯", "여섯", "일곱", "여덟", "아홉")

        /** 라운드별 글자 수(공백 포함) */
        val ROUND_CHARS: List<Int> = listOf(13, 16)
        val ROUNDS: Int = ROUND_CHARS.size

        /** 한 라운드에 들어갈 수 있는 숫자 개수 범위 (글자 수를 맞출 수 있는 범위) */
        private val DIGITS_PER_ROUND: IntRange = 4..8

        private const val FIRST_PROMPT = "아래 글자를 그대로 따라 입력해주세요.\n\n"
        private const val NEXT_PROMPT = "아래 글자를 그대로 따라 입력해주세요.\n\n"
        private const val FINAL_PROMPT = "감사합니다. 앱을 종료하겠습니다."

        fun countKeystrokes(text: String): Int = KeystrokeCounter.count(text)

        private fun normalize(text: String) = text.replace("\\s".toRegex(), "")
    }

    /** 이번 세션에 제시할 수열 (예: "셋 여덟 하나 여섯 다섯") */
    val sequences: List<String> = ROUND_CHARS.map { generateRound(it) }

    val totalKeystrokes: Int = sequences.sumOf { countKeystrokes(it) }

    override val maxIndex: Int = ROUNDS

    override fun getPrompt(index: Int): String = when (index) {
        0 -> FIRST_PROMPT + sequences[0]
        in 1 until ROUNDS -> NEXT_PROMPT + sequences[index]
        else -> FINAL_PROMPT
    }

    override fun isValidMessage(index: Int, text: String): Boolean {
        val target = sequences.getOrNull(index) ?: return true
        return normalize(text) == normalize(target)
    }

    /** 글자 수(공백 포함)가 정확히 [chars]인 수열을 만든다. */
    private fun generateRound(chars: Int): String {
        while (true) {
            val length = DIGITS_PER_ROUND.random(random)
            val round = List(length) { KOREAN_DIGITS.random(random) }.joinToString(" ")
            if (round.length == chars) return round
        }
    }
}
