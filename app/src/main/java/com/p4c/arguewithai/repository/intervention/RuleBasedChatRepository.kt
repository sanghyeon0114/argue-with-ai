package com.p4c.arguewithai.repository.intervention

/** RuleBasedChatbotActivity가 대화 로그를 남기는 저장소 (조건별로 다른 컬렉션 사용) */
interface RuleBasedChatRepository {
    suspend fun logStart(sessionId: String)
    suspend fun updateMessage(sessionId: String, sender: Sender, text: String, order: Int)
    /** @param totalChars 사용자가 보낸 메시지 전체의 글자 수(공백 포함) */
    suspend fun logExit(sessionId: String, finished: Boolean, method: ExitMethod, note: String? = null, totalChars: Int? = null)
}
