package com.p4c.arguewithai.app

/**
 * 실험 단계. 단계가 개입 여부와 개입 종류를 모두 결정한다.
 *  1 Baseline           — 개입 없음
 *  2 Number Input       — 숫자 따라 치기 (rule-based 챗봇 UI)
 *  3 Self-Affirmation   — 자기확언 따라 치기 (rule-based 챗봇)
 *  4 Self-Justification — 시청 이유 스스로 설명 (LLM 챗봇)
 *
 * [number] 는 Firestore(users/{ID}.intervention.stage, remoteCommand.stage)와
 * 세션 저장 경로(instagram_sessions/stage{N}/sessions)에 쓰이므로 바꾸지 말 것.
 */
enum class Stage(val number: Int, val label: String, val code: String) {
    BASELINE(1, "Baseline", "sky17"),
    NUMBER_INPUT(2, "Number Input", "tree42"),
    AFFIRMATION(3, "Self-Affirmation", "moon86"),
    JUSTIFICATION(4, "Self-Justification", "rain53");

    val hasIntervention: Boolean get() = this != BASELINE

    companion object {
        fun fromNumber(n: Int?): Stage? = entries.firstOrNull { it.number == n }

        /** 메인 화면 인증 코드 → 단계 */
        fun fromCode(code: String): Stage? = entries.firstOrNull { it.code == code.trim() }
    }
}
