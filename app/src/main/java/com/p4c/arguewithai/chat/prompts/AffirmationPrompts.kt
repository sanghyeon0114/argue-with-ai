package com.p4c.arguewithai.chat.prompts

/**
 * Self-Affirmation 개입 스크립트.
 *
 * TypeOut(Xu et al., CHI 2022) 방식을 따른다.
 * - 가치(keyword)는 개입 때마다 고르지 않고, 메인 화면에서 미리 1개 이상 골라 둔다.
 *   아무것도 고르지 않았으면 전체 가치 중 하나를 무작위로 쓴다.
 * - 개입이 뜨면 미리 고른 가치 중 하나를 무작위로 넣은 가치 문장을 보여 주고 그대로 따라 치게 한다. (질문 1)
 * - 이어서 행동 문장의 빈칸을 직접 떠올린 말로 채우게 한다. (질문 2)
 */
object AffirmationPrompts {
    val keyword: List<String> = listOf("자제력", "건강", "질서", "끈기", "자기인식", "자기관리", "책임감")

    /*
     * 문장 길이는 TypeOut 원문(Table 2) 타이핑 수에 맞췄다 (두벌식 타수, KeystrokeCounter 기준).
     * - 가치 문장: 원문 평균 약 28.6자 ↔ 아래 4개 평균 약 27.9타
     * - 행동 문장(즉흥 문구 제외): 원문 평균 약 25.1자 ↔ 아래 4개 평균 약 23타
     */

    /** {v} = 가치, {을를}/{은는}/{이가} = 가치의 받침에 맞춘 조사 */
    val templateValue: List<String> = listOf(
        "나는 {v}{이가} 소중하다",               // I { value, cherish } X
        "나에게 {v}{은는} 중요하다",          // X is { important, ... } to me
        "나는 {v}{이가} 중요하다고 믿는다",        // I { think, believe } X is important
        "나는 {v}{을를} 아끼는 사람이다"      // I { think, believe } I am a X person
    )

    /** 행동 문장. ____ 자리(문장 끝)에 참여자가 직접 떠올린 말을 쓴다 (TypeOut의 improvisation) */
    val templateAction: List<String> = listOf(
        "나는 폰을 내려놓고 ____",            // I can put down the phone { to, and } [ ]
        "나는 폰을 덜 쓰고 ____",             // I can use the { phone, app } less { to, and } [ ]
        "나는 앱을 종료하고 ____",            // I can { leave, quit } the app { to, and } [ ]
        "나는 화면을 잠그고 ____"             // I can lock the screen { to, and } [ ]
    )

    /**
     * 질문 2에서 행동 문장 아래에 보여 줄 예시 (TypeOut의 hint_text, 고정 2개).
     * TypeOut 원문: "e.g., finish work / enjoy a book"
     */
    const val ACTION_EXAMPLE: String = "예: 일을 끝낸다 / 책을 읽는다"

    val basePrompts: List<String> = listOf(
        "아래 문장을 그대로 입력해주세요.\n\n",
        "이번에는 ____ 자리에 하고 싶은 일을 직접 써서 아래 문장을 완성해 주세요.\n\n",
        "감사합니다. 앱을 종료하겠습니다."
    )

    val maxIndex: Int = basePrompts.lastIndex

    /** 미리 고른 가치 중 하나를 고른다. 직전에 쓴 가치는 (다른 선택지가 있으면) 피한다. */
    fun pickValue(selected: List<String>, lastValue: String?): String {
        val pool = selected.filter { it in keyword }.ifEmpty { keyword }
        val candidates = pool.filter { it != lastValue }.ifEmpty { pool }
        return candidates.random()
    }

    fun buildValueSentence(value: String): String =
        fillValue(templateValue.random(), value)

    fun fillValue(template: String, value: String): String {
        val batchim = hasBatchim(value)
        return template
            .replace("{v}", value)
            .replace("{을를}", if (batchim) "을" else "를")
            .replace("{은는}", if (batchim) "은" else "는")
            .replace("{이가}", if (batchim) "이" else "가")
    }

    private fun hasBatchim(word: String): Boolean {
        val c = word.lastOrNull() ?: return false
        if (c !in '가'..'힣') return false
        return (c - '가') % 28 != 0
    }

    // ---------------------------------------------------------------------------------
    // 입력 확인: TypeOut(OverlayActivity.endTimeout(), MEANINGFUL_TEXT 분기)과 같은 규칙
    // https://github.com/OrsonXu/TypeOut/blob/cffd68d8b625d3d4d917ef0fad8a1eb1ba3c99e9/app/src/main/java/com/aware/smartphoneuse/OverlayActivity.java#L720-L775
    //
    // TypeOut은 두 문장을 한 번에 제출받아 함께 확인하지만, 이 앱은 질문 1(가치), 질문 2(행동)를
    // 따로 받으므로 같은 규칙을 문장별로 나누어 적용한다.
    // ---------------------------------------------------------------------------------

    private fun noSpace(text: String): String = text.replace(" ", "")

    /**
     * 질문 1: 가치 문장을 그대로 따라 쳤는지 확인.
     * 1) 공백을 뺀 문장이 원문과 같으면 통과
     * 2) 길이(공백 포함)가 2글자 이상 다르면 실패
     * 3) 길이가 1글자 다르면, 한쪽이 다른 쪽을 포함할 때 통과 (한 글자 빠뜨림/더 침)
     * 4) 길이가 같으면, 같은 위치에서 틀린 글자가 1개 이하일 때 통과 (오타 1개 허용)
     */
    fun isValueSentenceCorrect(input: String, target: String): Boolean {
        val user = input.lowercase()
        val answer = target.lowercase()

        if (noSpace(user) == noSpace(answer)) return true
        if (Math.abs(user.length - answer.length) > 1) return false
        if (user.length != answer.length) {
            return user.contains(answer) || answer.contains(user)
        }
        val mismatches = user.indices.count { user[it] != answer[it] }
        return mismatches <= 1
    }

    /**
     * 질문 2: 행동 문장의 앞부분을 맞게 치고, 뒤에 2글자 이상 직접 썼는지 확인.
     * prefixLength = 템플릿에서 ____ 가 시작되는 위치 (TypeOut의 random_text[4])
     * 1) 입력 길이(공백 포함)가 prefixLength + 1 이하이면 실패 (직접 쓴 부분이 2글자 미만)
     * 2) 입력의 앞 prefixLength 글자를 공백 빼고 비교해 템플릿 앞부분과 같으면 통과
     * 3) 아니면 같은 위치에서 틀린 글자가 1개 이하일 때 통과 (오타 1개 허용)
     * 직접 쓴 부분의 내용은 확인하지 않는다.
     */
    fun isActionSentenceCorrect(input: String, template: String): Boolean {
        val user = input.lowercase()
        val answer = template.lowercase()
        val prefixLength = answer.indexOf("____").takeIf { it >= 0 } ?: return false

        if (user.length <= prefixLength + 1) return false
        if (noSpace(user.substring(0, prefixLength)) == noSpace(answer.substring(0, prefixLength))) return true
        val mismatches = (0 until prefixLength).count { user[it] != answer[it] }
        return mismatches <= 1
    }

    /**
     * @param valueSentence 질문 1에서 보여 준 가치 문장
     * @param actionTemplate 질문 2에서 보여 준 행동 문장 템플릿
     */
    fun isValidMessage(index: Int, text: String, valueSentence: String?, actionTemplate: String?): Boolean =
        when (index) {
            0 -> valueSentence != null && isValueSentenceCorrect(text, valueSentence)
            1 -> actionTemplate != null && isActionSentenceCorrect(text, actionTemplate)
            else -> true
        }
}
