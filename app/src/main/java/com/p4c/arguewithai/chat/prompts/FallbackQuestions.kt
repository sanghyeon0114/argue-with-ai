package com.p4c.arguewithai.chat.prompts

import android.content.Context
import com.p4c.arguewithai.utils.Logger
import org.json.JSONArray

/**
 * Firebase AI 호출이 실패(에러·시간 초과·응답 해석 실패)했을 때 쓰는 대체 질문.
 * tools/generate_fallback_questions.py 로 미리 생성해 둔 assets 의 질문 중 하나를 무작위로 고른다.
 *
 *  stage 0 → q1.json : 앱 실행 의도 확인 (첫 질문 형태)
 *  stage 1 → q2.json : 의미성 인식 (성의 없는 답 뒤의 재질문 형태, 2문장)
 *  stage 2 → q3.json : 후회 및 감정 인식 (성의 없는 답 뒤의 재질문 형태, 2문장)
 *
 * 질문 1은 항상 stage 0, 질문 2는 stage 1·2 중 하나다. 질문 2로 넘어갈 때는 [next]를 쓴다.
 */
object FallbackQuestions {
    private val FILES = listOf("q1.json", "q2.json", "q3.json")

    /** assets 파일을 읽지 못했을 때 쓰는 최후의 기본 문장 */
    private val DEFAULTS = listOf(
        "10분째 보고 있어서 잠깐 말 걸어 봤어요. 처음에 어떤 마음으로 앱을 켰나요?",
        "조금만 더 듣고 싶어요. 방금 보낸 10분은 어떤 시간이었나요?",
        "느낌 그대로 말해도 괜찮아요. 지금 돌아보면 만족스러운가요, 아쉬운가요?",
    )

    /** 질문 1에 성의 있게 답한 뒤, 질문 2로 넘어갈 때 앞에 붙이는 짧은 받아 주기 문장 */
    private val ACKS = listOf("그렇군요.", "그럴 수 있죠.", "이야기해 줘서 고마워요.", "그런 이유였군요.")

    /**
     * 질문 2(stage 1, 2)로 넘어갈 때의 대체 문장.
     * q2/q3.json 은 재질문 형태("조금만 더 듣고 싶어요. <질문>")라서, 질문 부분만 떼어 받아 주기 문장과 잇는다.
     */
    fun next(context: Context, stage: Int): String {
        val question = random(context, stage).substringAfter(". ").trim()
        return "${ACKS.random()} $question"
    }

    private val cache = arrayOfNulls<List<String>>(FILES.size)

    fun random(context: Context, stage: Int): String {
        val idx = stage.coerceIn(0, FILES.lastIndex)
        return load(context, idx).randomOrNull() ?: DEFAULTS[idx]
    }

    @Synchronized
    private fun load(context: Context, idx: Int): List<String> {
        cache[idx]?.let { return it }
        val list = runCatching {
            context.assets.open(FILES[idx]).bufferedReader(Charsets.UTF_8).use { reader ->
                val arr = JSONArray(reader.readText())
                List(arr.length()) { arr.getString(it).trim() }.filter { it.isNotEmpty() }
            }
        }.onFailure { Logger.e("[FallbackQuestions] failed to load ${FILES[idx]}", it) }
            .getOrDefault(emptyList())
        cache[idx] = list
        return list
    }
}
