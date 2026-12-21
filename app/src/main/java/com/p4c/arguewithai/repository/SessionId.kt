package com.p4c.arguewithai.repository

/**
 * @param stage 세션이 시작된 실험 단계(1~4, Stage.number). Firestore 경로(instagram_sessions/stageN/sessions/...)에 쓰이며,
 *              세션 도중 단계가 바뀌어도 시작 시점의 단계 폴더에 끝까지 기록되도록 ID 에 함께 보관한다.
 */
data class SessionId(val value: String, val app: String = "", val stage: Int = 1)
