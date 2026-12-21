package com.p4c.arguewithai.repository

object FirebaseConfig {
    const val ROOT_COLLECTION = "users"

    /**
     * users/{참여자 ID} 아래 데이터 구분
     *  - Field : 현장 실험(실험 모드) 연구 데이터 — 세션 로그, 개입 대화
     *      Field/{instagram_sessions|youtube_sessions|sessions}/stage{N}/{sessionId}/(screens|keyboard)
     *      Field/{blocking|affirmation|justification}/chats/{sessionId}/messages
     *  - Pilot : 사전 실험 모드의 개입 시행 기록 (과제 수행 시간, 글자 수)
 *      Pilot/{Number-Input|Self-Affirmation|Self-Justification}/trials/{trialId}
     * users/{참여자 ID} 문서 자체의 필드(userInfo, intervention, remoteCommand, experiment 등)는 그대로 둔다.
     * (필드가 없는 문서는 users 목록 조회에 나타나지 않으므로 참가자 문서에는 필드가 남아 있어야 한다)
     */
    const val FIELD = "Field"
    const val PILOT = "Pilot"
    /** Field/{blocking|affirmation|justification} 문서 아래 개입 세션 컬렉션 이름 */
    const val CHATS = "chats"

    /** 단계별 세션 컬렉션 이름. 예: stage1 (Baseline) ~ stage4 (Self-Justification). Stage.number 참고 */
    fun stageDocId(stage: Int): String = "stage$stage"

    object User {
        const val INSTAGRAM_SESSIONS = "instagram_sessions"
        const val YOUTUBE_SESSIONS = "youtube_sessions"
        const val SESSIONS = "sessions"
        const val PROFILES = "profiles"

        object Profiles {
            const val ACCESSIBILITY = "accessibility"
        }

        object Sessions {
            const val SCREENS = "screens"
            const val KEYBOARD = "keyboard"
        }

        const val BLOCKING = "blocking"
        const val AFFIRMATION = "affirmation"
        const val JUSTIFICATION = "justification"

        object Blocking {
            const val MESSAGES = "messages"
            const val EXIT = "exit"
        }

        object Affirmation {
            const val MESSAGES = "messages"
            const val EXIT = "exit"
        }

        object Justification {
            const val MESSAGES = "messages"
            const val SCORE = "score"
            /** 챗봇 메시지를 LLM 이 생성했는지 (false: assets 대체 질문·고정 문장) */
            const val IS_LLM = "isLlm"
            const val EXIT = "exit"
        }
    }
}
